package com.github.kusa233.tablet.net

import com.github.kusa233.tablet.persistence.PatientData
import io.netty.bootstrap.Bootstrap
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioSocketChannel
import io.netty.handler.codec.LengthFieldBasedFrameDecoder
import io.netty.handler.codec.LengthFieldPrepender
import io.netty.handler.codec.string.StringDecoder
import io.netty.handler.codec.string.StringEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * The game client's network connection to the simulation server.
 *
 * Requests are fire-and-forget with ack correlation; incoming rosters
 * (WELCOME/TICK) replace [latestPatients] atomically for the UI to poll on
 * the render thread.
 */
class SimulationClient(
    private val host: String = "127.0.0.1",
    private val port: Int = NettySimulationServer.DEFAULT_PORT,
) {
    private val group = NioEventLoopGroup(1)
    private var channel: io.netty.channel.Channel? = null
    private val nextId = AtomicLong(1)

    /** Latest full roster pushed by the server (atomic for UI polling). */
    @Volatile
    var latestPatients: List<PatientData> = emptyList()
        private set

    /** Latest server tick seen. */
    @Volatile
    var latestTick: Long = 0
        private set

    /** True once WELCOME has arrived (connection usable). */
    @Volatile
    var ready: Boolean = false
        private set

    /** Pending acks by correlation id. */
    private val acks: BlockingQueue<Long> = LinkedBlockingQueue()

    /** Latest error string from the server, if any. */
    @Volatile
    var lastError: String = ""
        private set

    /** Connect (blocking). Throws on failure. */
    fun connect() {
        val bootstrap = Bootstrap()
        bootstrap.group(group)
            .channel(NioSocketChannel::class.java)
            .option(ChannelOption.TCP_NODELAY, true)
            .handler(object : ChannelInitializer<SocketChannel>() {
                override fun initChannel(ch: SocketChannel) {
                    ch.pipeline()
                        .addLast(
                            LengthFieldBasedFrameDecoder(Protocol.MAX_FRAME, 0, 4, 0, 4),
                            LengthFieldPrepender(4),
                            StringDecoder(StandardCharsets.UTF_8),
                            StringEncoder(StandardCharsets.UTF_8),
                            ClientHandler(),
                        )
                }
            })
        channel = bootstrap.connect(host, port).sync().channel()
    }

    /** Close the connection. */
    fun close() {
        channel?.close()
        group.shutdownGracefully()
    }

    /** Send a request envelope; returns its correlation id. */
    private fun send(env: Envelope): Long {
        val id = nextId.incrementAndGet()
        channel?.writeAndFlush(Protocol.encode(env.copy(id = id)))
        return id
    }

    /** Wait for the ack matching [id]; true when it arrived in time. */
    private fun awaitAck(id: Long, timeoutMs: Long = 2000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val got = acks.poll(50, TimeUnit.MILLISECONDS)
            if (got == id) return true
            // Stale acks from earlier calls are simply consumed.
        }
        return false
    }

    /** Ask the server to admit [count] poisoned arrivals. */
    fun admit(count: Int = 1): Boolean {
        val id = send(Envelope(kind = Envelope.ADMIT, number = count.toDouble()))
        return awaitAck(id)
    }

    /** Give a drug to a patient over the network. */
    fun administer(patientId: String, drugId: String, mg: Double): Boolean {
        val id = send(
            Envelope(
                kind = Envelope.ADMINISTER,
                patient = PatientData(
                    id = patientId, name = "", params = PatientDataStub.params,
                    bloodGas = emptyList(),
                ),
                string = drugId,
                number = mg,
            )
        )
        return awaitAck(id)
    }

    /** Defibrillate a patient over the network. */
    fun defibrillate(patientId: String): Boolean {
        val id = send(
            Envelope(
                kind = Envelope.DEFIBRILLATE,
                patient = PatientData(
                    id = patientId, name = "", params = PatientDataStub.params,
                    bloodGas = emptyList(),
                ),
            )
        )
        return awaitAck(id)
    }

    /** Transport (remove) a patient over the network. */
    fun remove(patientId: String): Boolean {
        val id = send(
            Envelope(
                kind = Envelope.REMOVE,
                patient = PatientData(
                    id = patientId, name = "", params = PatientDataStub.params,
                    bloodGas = emptyList(),
                ),
            )
        )
        return awaitAck(id)
    }

    /** Ask the server to persist everyone right now. */
    fun saveAll(): Boolean {
        val id = send(Envelope(kind = Envelope.SAVE_ALL))
        return awaitAck(id)
    }

    /** Say hello; the WELCOME reply flips [ready] and delivers the roster. */
    fun hello(): Boolean {
        val id = send(Envelope(kind = Envelope.HELLO))
        val deadline = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < deadline) {
            if (ready) return true
            Thread.sleep(25)
        }
        return false
    }

    /** Pause/resume the simulation on the server. */
    fun setPaused(paused: Boolean): Boolean {
        val id = send(Envelope(kind = Envelope.PAUSE, number = if (paused) 1.0 else 0.0))
        return awaitAck(id)
    }

    inner class ClientHandler : ChannelInboundHandlerAdapter() {
        override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
            val text = msg as String
            val env = runCatching { Protocol.decode(text) }.getOrElse { return }
            when (env.kind) {
                Envelope.WELCOME -> {
                    latestTick = env.number.toLong()
                    latestPatients = env.patients
                    ready = true
                    if (env.id != 0L) acks.offer(env.id)
                }

                Envelope.TICK -> {
                    latestTick = env.number.toLong()
                    latestPatients = env.patients
                }

                Envelope.ACK -> acks.offer(env.id)

                Envelope.ERROR -> {
                    lastError = env.string
                    // Still release the caller waiting on this id.
                    if (env.id != 0L) acks.offer(env.id)
                }
            }
        }

        override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
            ready = false
            ctx.close()
        }
    }
}

/** Minimal PatientData stub for id-only envelopes (the server only reads id). */
private object PatientDataStub {
    val params = com.github.kusa233.tablet.persistence.PatientParamsData(
        ageYears = 30, sex = "M", weightKg = 70.0, lungHealth = 1.0,
        renalFunction = 1.0, cardiacIndex = 3.0, basalMetabolicRate = 1.0,
        hemoglobin = 15.0, fixedRenalAcidExcretion = 60.0, feverFactor = 1.0,
        comorbidityTolerance = 1.0,
    )
}
