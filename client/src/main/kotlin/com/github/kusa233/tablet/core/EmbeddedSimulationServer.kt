package com.github.kusa233.tablet.core

import com.github.kusa233.tablet.net.NettySimulationServer
import com.github.kusa233.tablet.persistence.PatientStore
import com.github.kusa233.tablet.server.PatientManager
import com.github.kusa233.tablet.server.ServerCommand
import com.github.kusa233.tablet.server.SimulationServer
import java.nio.file.Path

/**
 * The integrated simulation server hosted inside the client process (like a
 * "single-player with LAN" server): the client connects to it over the same
 * TCP protocol it would use for a remote server. It keeps a fixed default
 * port when free (so an external client can also join), and falls back to an
 * ephemeral port when taken. Server-side persistence lives under
 * saves/server-patients and survives across runs.
 */
class EmbeddedSimulationServer(
    preferredPort: Int = NettySimulationServer.DEFAULT_PORT,
    saveDir: Path = Path.of("saves", "server-patients"),
) {
    val patients = PatientManager()
    private val store = PatientStore(saveDir)
    private val simulation = SimulationServer(patients, store)
    private val net = NettySimulationServer(patients, simulation, port = preferredPort)

    /** The port to point a client at (available after [start]). */
    val port: Int get() = net.boundPort

    @Volatile
    var running: Boolean = false
        private set

    /** Bind the port, restore saved patients and start the tick loop. */
    fun start() {
        if (running) return
        running = true
        // Restore patients from the previous session before the loop starts,
        // so the first roster push already contains them.
        runCatching {
            val restored = kotlinx.coroutines.runBlocking { store.loadAll() }
            restored.forEach { simulation.submit(ServerCommand.AddPatient(it)) }
            if (restored.isNotEmpty()) println("[embedded] restored ${restored.size} patients")
        }
        net.start()
        net.attachTickBroadcast()
    }

    /**
     * Full stop: final persistence flush (inside the simulation shutdown),
     * close client connections and release the port. Blocking.
     */
    fun stop() {
        if (!running) return
        running = false
        net.shutdown()
    }
}
