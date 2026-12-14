package com.github.kusa233.tablet.server

import com.github.kusa233.tablet.persistence.PatientPersistence
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Immutable server snapshot published to the UI on every tick. */
data class ServerSnapshot(
    val tick: Long,
    val tickDurationNanos: Long,
    val patientCount: Int,
)

/**
 * The simulation server: a fixed-rate tick loop (100 ms = 1 tick) running as a
 * Kotlin coroutine. Each tick advances every patient in parallel via async
 * coroutines, then publishes a snapshot. Persistence requests are handed to an
 * asynchronous IO channel — everything that can be async is async.
 */
class SimulationServer(
    private val patients: PatientManager,
    val persistence: PatientPersistence,
    tickListener: (ServerSnapshot) -> Unit = {},
) {
    companion object {
        /** One tick = 100 ms. */
        const val TICK_MILLIS: Long = 100
        const val TICK_NANOS: Long = TICK_MILLIS * 1_000_000
        const val AUTOSAVE_TICK_PERIOD: Long = 50 // autosave every 50 ticks (5 s)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineName("tablet-server"))
    private val commands = Channel<ServerCommand>(Channel.UNLIMITED)

    private val tickCounter = AtomicLong(0)
    private var lastTickDuration = 0L

    private val running = AtomicBoolean(false)
    private val shutdown = AtomicBoolean(false)
    private var loopJob: Job? = null
    private var lastAutosaveTick: Long = 0

    /** Monotonic tick number (also used for serialization). */
    val tick: Long get() = tickCounter.get()

    /**
     * When true the loop idles: no commands are applied, no patients step,
     * and the tick counter freezes (the game client's pause menu sets this).
     */
    @Volatile
    var paused: Boolean = false

    /** Non-blocking snapshot for UI polling; updated every tick. */
    @Volatile
    var snapshot: ServerSnapshot = ServerSnapshot(0, 0, 0)
        private set

    /** Listener invoked (on the loop coroutine) after every completed tick. */
    private val listener: (ServerSnapshot) -> Unit = tickListener

    /** Start the fixed-rate tick loop (idempotent). */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        loopJob = scope.launch { runLoop() }
    }

    /** Queue a command (e.g. add/remove patient) — async, non-blocking. */
    fun submit(command: ServerCommand) {
        if (!shutdown.get()) commands.trySend(command)
    }

    /** Stop the loop, flush persistence, and close resources. Blocking; for shutdown. */
    fun shutdownBlocking() {
        if (!shutdown.compareAndSet(false, true)) return
        running.set(false)
        // Cancel the loop first so no tick races the final save.
        loopJob?.cancel()
        runBlocking {
            withTimeout(5000) {
                persistence.saveAll(patients.all(), tickCounter.get())
            }
        }
        commands.close()
        scope.cancel()
    }

    private suspend fun runLoop() {
        var nextTickAt = System.nanoTime()
        while (scope.isActive) {
            // Fixed-rate scheduling: drift-compensated 100 ms period.
            val start = System.nanoTime()
            if (!paused) {
                try {
                    tickOnce()
                } catch (t: Throwable) {
                    println("[server] tick $tick failed: $t")
                }
            }
            val duration = System.nanoTime() - start
            lastTickDuration = duration
            nextTickAt += TICK_NANOS
            val now = System.nanoTime()
            if (nextTickAt - now > 0) {
                delay((nextTickAt - now) / 1_000_000)
            } else {
                // Running behind: resynchronize instead of drifting into a burst.
                nextTickAt = now
            }
        }
    }

    /** One tick: apply queued commands, step all patients in parallel, publish. */
    private suspend fun tickOnce() = coroutineScope {
        // 1) Drain queued commands (add/remove patient, interventions).
        while (true) {
            val command = commands.tryReceive().getOrNull() ?: break
            applyCommand(command)
        }

        // 2) Advance every patient in parallel (async coroutines).
        val all = patients.all()
        all.forEach { patient ->
            launch(Dispatchers.Default) { patient.advanceTick() }
        }

        // 3) Publish the snapshot.
        val t = tickCounter.incrementAndGet()
        snapshot = ServerSnapshot(t, lastTickDuration, all.size)
        listener(snapshot)

        // 4) Periodic asynchronous autosave.
        if (t - lastAutosaveTick >= AUTOSAVE_TICK_PERIOD) {
            lastAutosaveTick = t
            val toSave = all.toList()
            launch(Dispatchers.IO) { persistence.saveAll(toSave, t) }
        }
    }

    private fun applyCommand(command: ServerCommand) {
        when (command) {
            is ServerCommand.AddPatient -> patients.add(command.patient)
            is ServerCommand.RemovePatient -> patients.remove(command.id)
        }
    }
}

/** Commands queued from any thread, applied at the start of a tick. */
sealed interface ServerCommand {
    data class AddPatient(val patient: Patient) : ServerCommand
    data class RemovePatient(val id: java.util.UUID) : ServerCommand
}
