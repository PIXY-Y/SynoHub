package com.synohub.core.dsm

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface UploadNameChoice {
    data object Skip : UploadNameChoice
    data object Overwrite : UploadNameChoice
    data class Rename(val name: String) : UploadNameChoice
}

fun validUploadName(name: String): Boolean = name.isNotBlank() && name !in setOf(".", "..") &&
    name.none { it == '/' || it == '\\' || it.code < 32 } && name.toByteArray().size <= 255

data class UploadNameConflict internal constructor(val account: String, val directory: String, val name: String,
    internal val decision: CompletableDeferred<UploadNameChoice> = CompletableDeferred())

class UploadNamePrompts {
    private val pending = MutableStateFlow(emptyList<UploadNameConflict>())
    val requests = pending.asStateFlow()

    internal suspend fun ask(account: String, directory: String, name: String): UploadNameChoice {
        val prompt = UploadNameConflict(account, directory, name)
        pending.update { it + prompt }
        return try { prompt.decision.await() } finally { pending.update { it - prompt } }
    }

    fun respond(prompt: UploadNameConflict, choice: UploadNameChoice) {
        if (choice is UploadNameChoice.Rename && (!validUploadName(choice.name) || choice.name == prompt.name)) return
        prompt.decision.complete(choice)
    }
}

/** Missing overwrite means exclusive create in both File Station v2 and v3, including after a rename. */
internal suspend fun resolveUploadName(
    initial: String, ask: suspend (String) -> UploadNameChoice, write: suspend (String, Boolean?) -> Unit
): String? {
    var name = initial
    var overwrite: Boolean? = null
    while (true) {
        try {
            write(name, overwrite)
            return name
        } catch (e: DsmException) {
            if (overwrite == true || !e.isUploadNameConflict) throw e
        }
        when (val choice = ask(name)) {
            UploadNameChoice.Skip -> return null
            UploadNameChoice.Overwrite -> overwrite = true
            is UploadNameChoice.Rename -> { name = choice.name; overwrite = null }
        }
    }
}

/** Two files selected in one batch can have the same name. Never write the same NAS path concurrently. */
internal class UploadPathLocks {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = mutableMapOf<Pair<String?, String>, Entry>()
    suspend fun withPath(account: String?, path: String, write: suspend () -> Unit) {
        val key = account to path.lowercase()
        val entry = synchronized(entries) { entries.getOrPut(key) { Entry() }.also { it.users++ } }
        try { entry.mutex.withLock { write() } }
        finally { synchronized(entries) { if (--entry.users == 0) entries.remove(key) } }
    }
}
