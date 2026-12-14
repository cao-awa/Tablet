package com.github.kusa233.tablet.net

import com.github.kusa233.tablet.persistence.PatientData
import com.github.kusa233.tablet.server.Patient
import com.github.kusa233.tablet.server.PatientManager
import com.github.kusa233.tablet.server.Poisonings
import com.github.kusa233.tablet.server.ServerCommand
import com.github.kusa233.tablet.server.SimulationServer
import io.netty.bootstrap.ServerBootstrap
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioServerSocketChannel
import io.netty.handler.codec.LengthFieldBasedFrameDecoder
import io.netty.handler.codec.LengthFieldPrepender
import io.netty.handler.codec.string.StringDecoder
import io.netty.handler.codec.string.StringEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong

/**
 * The Netty simulation server: hosts the [SimulationServer] tick loop and
 * speaks the [Envelope] protocol over TCP (length-prefixed UTF-8 JSON).
 *
 * One connection = one game client. Requests are applied to the server as
 * commands; the full roster state is broadcast to every client on each tick.
 */
class NettySimulationServer(
    private val patients: PatientManager,
    private val simulation: SimulationServer,
    private val port: Int = DEFAULT_PORT,
) {
    companion object {
        const val DEFAULT_PORT = 25170

        /** Max frame size guard: a full roster of patients fits easily. */
        private const val MAX_FRAME = 4 * 1024 * 1024
    }

    private val boss = NioEventLoopGroup(1)
    private val worker = NioEventLoopGroup()
    private var serverChannel: io.netty.channel.Channel? = null
    private val clients = java.util.concurrent.ConcurrentHashMap<ChannelHandlerContext, Boolean>()

    /** The actually bound port (useful when constructed with port 0). */
    var boundPort: Int = port
        private set

    /** Correlation ids for the requests this server originates (rare). */
    private val nextId = AtomicLong(1)

    /** Rolling arrival counter for admits (cycles the poison archetypes). */
    private var admitCounter = 0

    /** Start the simulation tick loop and bind the TCP port. */
    fun start() {
        simulation.start()
        val bootstrap = ServerBootstrap()
        bootstrap.group(boss, worker)
            .channel(NioServerSocketChannel::class.java)
            .childOption(ChannelOption.TCP_NODELAY, true)
            .childHandler(object : ChannelInitializer<SocketChannel>() {
                override fun initChannel(ch: SocketChannel) {
                    ch.pipeline()
                        .addLast(
                            LengthFieldBasedFrameDecoder(MAX_FRAME, 0, 4, 0, 4),
                            LengthFieldPrepender(4),
                            StringDecoder(StandardCharsets.UTF_8),
                            StringEncoder(StandardCharsets.UTF_8),
                            ServerHandler(),
                        )
                }
            })
        serverChannel = bootstrap.bind(port).sync().channel()
        boundPort = (serverChannel!!.localAddress() as java.net.InetSocketAddress).port
        println("[net] simulation server listening on port $boundPort")
    }

    /** Stop accepting connections, close clients, shut the simulation down. */
    fun shutdown() {
        serverChannel?.close()
        clients.keys.forEach { it.close() }
        worker.shutdownGracefully()
        boss.shutdownGracefully()
        simulation.shutdownBlocking()
        println("[net] simulation server stopped")
    }

    /** Push the full roster to every connected client. */
    fun broadcastTick(tick: Long) {
        if (clients.isEmpty()) return
        val roster = patients.all().map { PatientCodec.toData(it) }
        val envelope = Envelope(
            kind = Envelope.TICK,
            number = tick.toDouble(),
            patients = roster,
        )
        val text = Protocol.encode(envelope)
        clients.keys.forEach { ctx ->
            ctx.writeAndFlush(text)
        }
    }

    /** Attach the tick listener that broadcasts the roster each tick. */
    fun attachTickBroadcast() {
        // SimulationServer exposes `snapshot` but no listener hook post-construction;
        // the broadcast runs on its own fast poller instead (cheap: roster is small).
        Thread {
            while (true) {
                val snap = simulation.snapshot
                broadcastTick(snap.tick)
                try {
                    Thread.sleep(SimulationServer.TICK_MILLIS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }.apply {
            isDaemon = true
            name = "net-broadcast"
        }.start()
    }

    inner class ServerHandler : ChannelInboundHandlerAdapter() {
        override fun channelActive(ctx: ChannelHandlerContext) {
            clients[ctx] = true
            println("[net] client connected (${clients.size} online)")
        }

        override fun channelInactive(ctx: ChannelHandlerContext) {
            clients.remove(ctx)
            println("[net] client disconnected (${clients.size} online)")
        }

        override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
            val text = msg as String
            val envelope = runCatching { Protocol.decode(text) }.getOrElse {
                ctx.writeAndFlush(Protocol.encode(Envelope(kind = Envelope.ERROR, string = "bad envelope")))
                return
            }
            handleRequest(ctx, envelope)
        }

        override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
            println("[net] client error: $cause")
            ctx.close()
        }
    }

    /** Apply one client request to the simulation. */
    private fun handleRequest(ctx: ChannelHandlerContext, env: Envelope) {
        when (env.kind) {
            Envelope.HELLO -> {
                ctx.writeAndFlush(
                    Protocol.encode(
                        Envelope(
                            kind = Envelope.WELCOME,
                            id = env.id,
                            number = simulation.snapshot.tick.toDouble(),
                            patients = patients.all().map { PatientCodec.toData(it) },
                        )
                    )
                )
            }

            Envelope.ADMIT -> {
                // Admit N poisoned arrivals; the archetype cycles by counter.
                val count = env.number.toInt().coerceIn(1, 5)
                repeat(count) { i ->
                    val patient = Poisonings.admit(admitCounter++) { name, params ->
                        val p = Patient.create(name, params)
                        // New admissions get their save file immediately.
                        val toSave = listOf(p)
                        Thread {
                            runCatching {
                                kotlinx.coroutines.runBlocking {
                                    simulation.persistence.saveAll(toSave, 0L)
                                }
                            }
                        }.apply { isDaemon = true }.start()
                        p
                    }
                    simulation.submit(ServerCommand.AddPatient(patient))
                }
                ctx.writeAndFlush(Protocol.encode(Envelope(kind = Envelope.ACK, id = env.id)))
            }

            Envelope.ADMINISTER -> {
                val id = runCatching { java.util.UUID.fromString(env.patient?.id) }.getOrNull()
                val patient = id?.let { patients.get(it) }
                if (patient != null) {
                    patient.administerDrug(env.string, env.number)
                    ctx.writeAndFlush(Protocol.encode(Envelope(kind = Envelope.ACK, id = env.id)))
                } else {
                    ctx.writeAndFlush(
                        Protocol.encode(Envelope(kind = Envelope.ERROR, id = env.id, string = "unknown patient"))
                    )
                }
            }

            Envelope.DEFIBRILLATE -> {
                val id = runCatching { java.util.UUID.fromString(env.patient?.id) }.getOrNull()
                val patient = id?.let { patients.get(it) }
                if (patient != null) {
                    val shocked = com.github.kusa233.tablet.bridge.PhysiologyBridge.defibrillate(
                        patient.bloodGas, patient.params
                    )
                    patient.updateState { shocked }
                    ctx.writeAndFlush(Protocol.encode(Envelope(kind = Envelope.ACK, id = env.id)))
                } else {
                    ctx.writeAndFlush(
                        Protocol.encode(Envelope(kind = Envelope.ERROR, id = env.id, string = "unknown patient"))
                    )
                }
            }

            Envelope.REMOVE -> {
                val id = runCatching { java.util.UUID.fromString(env.patient?.id) }.getOrNull()
                if (id != null) {
                    simulation.submit(ServerCommand.RemovePatient(id))
                    ctx.writeAndFlush(Protocol.encode(Envelope(kind = Envelope.ACK, id = env.id)))
                } else {
                    ctx.writeAndFlush(
                        Protocol.encode(Envelope(kind = Envelope.ERROR, id = env.id, string = "bad id"))
                    )
                }
            }

            Envelope.SAVE_ALL -> {
                val all = patients.all().toList()
                val tickNow = simulation.tick
                Thread {
                    runCatching {
                        kotlinx.coroutines.runBlocking {
                            simulation.persistence.saveAll(all, tickNow)
                        }
                    }
                }.apply { isDaemon = true }.start()
                ctx.writeAndFlush(Protocol.encode(Envelope(kind = Envelope.ACK, id = env.id)))
            }

            Envelope.PAUSE -> {
                simulation.paused = env.number != 0.0
                ctx.writeAndFlush(Protocol.encode(Envelope(kind = Envelope.ACK, id = env.id)))
            }

            else -> ctx.writeAndFlush(
                Protocol.encode(Envelope(kind = Envelope.ERROR, id = env.id, string = "unknown kind ${env.kind}"))
            )
        }
    }
}
