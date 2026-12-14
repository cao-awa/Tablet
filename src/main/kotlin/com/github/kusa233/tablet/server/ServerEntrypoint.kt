package com.github.kusa233.tablet.server

import com.github.kusa233.tablet.net.NettySimulationServer
import com.github.kusa233.tablet.persistence.PatientStore
import java.nio.file.Path

/**
 * Standalone simulation server launcher: `java -jar TabletServer-all.jar
 * [port]`. Hosts the physiology tick loop and listens for game clients.
 */
object ServerEntrypoint {
    @JvmStatic
    fun main(args: Array<String>) {
        val port = args.firstOrNull()?.toIntOrNull() ?: NettySimulationServer.DEFAULT_PORT
        // The server owns its own save directory (saves/server-patients).
        val store = PatientStore(Path.of("saves", "server-patients"))
        val patients = PatientManager()
        val simulation = SimulationServer(patients, store)
        val net = NettySimulationServer(patients, simulation, port)

        // Restore any patients from a previous server session.
        Thread {
            runCatching {
                val restored = kotlinx.coroutines.runBlocking { store.loadAll() }
                restored.forEach { simulation.submit(ServerCommand.AddPatient(it)) }
                if (restored.isNotEmpty()) println("[server] restored ${restored.size} patients")
            }
        }.apply { isDaemon = true }.start()

        net.start()
        net.attachTickBroadcast()

        Runtime.getRuntime().addShutdownHook(Thread {
            net.shutdown()
        })

        println("[server] running — Ctrl+C to stop")
        Thread.currentThread().join()
    }
}
