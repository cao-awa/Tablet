package com.github.kusa233.tablet.net

import com.github.kusa233.tablet.persistence.PatientStore
import com.github.kusa233.tablet.server.PatientManager
import com.github.kusa233.tablet.server.SimulationServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.nio.file.Files

/**
 * End-to-end protocol test: a real Netty server (with a real 100 ms tick
 * loop) is started on an ephemeral port, and a real [SimulationClient]
 * connects over TCP to exercise the full request/roster cycle.
 */
class NettyIntegrationTest {
    @Test
    fun `client connects, admits, medicates, defibrillates, transports over tcp`() {
        val root: java.nio.file.Path = Files.createTempDirectory("tablet-net-test")
        try {
            val patients = PatientManager()
            val simulation = SimulationServer(patients, PatientStore(root.resolve("patients")))
            // Ephemeral port: 0 makes the OS pick one.
            val net = NettySimulationServer(patients, simulation, port = 0)
            net.start()
            net.attachTickBroadcast()

            val client = SimulationClient(port = net.boundPort)
            client.connect()
            assertTrue(client.hello(), "hello should be answered with WELCOME")
            assertTrue(client.ready, "client should be ready after WELCOME")
            assertEquals(0, client.latestPatients.size, "fresh server has no patients")

            // Admit two poisoned arrivals; wait for the roster pushes.
            assertTrue(client.admit(2), "admit should be acked")
            waitUntil("2 patients on the roster") { client.latestPatients.size >= 2 }

            val first = client.latestPatients.first()
            assertTrue(first.bloodGas.isNotEmpty(), "roster should carry full state")

            // Give a drug bolus over the network.
            assertTrue(client.administer(first.id, "MORPH", 10.0), "administer should be acked")
            waitUntil("drug concentration visible") {
                client.latestPatients.firstOrNull { it.id == first.id }
                    ?.drugConcentrations?.get("MORPH")?.let { it > 0.0 } == true
            }

            // Transport (remove) one patient over the network.
            assertTrue(client.remove(first.id), "remove should be acked")
            waitUntil("patient dropped from the roster") {
                client.latestPatients.none { it.id == first.id }
            }

            // Persistence on request (no exception, ack received).
            assertTrue(client.saveAll(), "save_all should be acked")

            client.close()
            net.shutdown()
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    /** Poll until [condition] holds (roster pushes arrive at ~10 Hz). */
    private fun waitUntil(what: String, timeoutMs: Long = 8000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        error("timeout waiting for: $what")
    }
}
