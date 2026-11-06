package org.libreframe.app.studio.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Shares one execution among concurrent callers asking for the same key. The work runs in [scope], not in the first
 * caller, so one caller being cancelled never breaks the others; the work itself is cancelled only when its LAST
 * waiter leaves. Block failures are delivered to every waiter, so blocks are expected to return null instead of throwing.
 */
internal class Coalescer<K : Any, V>(private val scope: CoroutineScope) {
    private class Flight<V>(val deferred: Deferred<V>) {
        var waiters = 0
    }

    private val lock = Any()
    private val flights = HashMap<K, Flight<V>>()

    val activeCount: Int get() = synchronized(lock) { flights.size }

    suspend fun join(key: K, block: suspend () -> V): V {
        var created: Flight<V>? = null
        val flight = synchronized(lock) {
            val joined = flights[key] ?: Flight(scope.async(start = CoroutineStart.LAZY) { block() }).also { fresh ->
                flights[key] = fresh
                fresh.deferred.invokeOnCompletion { forget(key, fresh) }
                created = fresh
            }
            joined.waiters++
            joined
        }
        created?.deferred?.start()
        try {
            return flight.deferred.await()
        } finally {
            leave(key, flight)
        }
    }

    private fun forget(key: K, flight: Flight<V>) {
        synchronized(lock) {
            if (flights[key] === flight) flights.remove(key)
        }
    }

    private fun leave(key: K, flight: Flight<V>) {
        val abandon = synchronized(lock) {
            flight.waiters--
            val abandoned = flight.waiters == 0 && !flight.deferred.isCompleted
            if (abandoned && flights[key] === flight) flights.remove(key)
            abandoned
        }
        if (abandon) flight.deferred.cancel()
    }
}
