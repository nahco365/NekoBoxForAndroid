package io.nekohasekai.sagernet.ui.protocol

import android.system.Os
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream

internal object ProtocolCatalog {
    private const val DIRECTORY = "protocols"
    private val directory get() = File(app.filesDir, DIRECTORY)
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    private var cached: ProtocolSnapshot? = null

    @Synchronized
    fun snapshot(): ProtocolSnapshot {
        cached?.let { return it }
        val bundled = linkedMapOf<String, ProtocolSpec>()
        for (name in app.assets.list(DIRECTORY).orEmpty().sorted()) {
            if (!name.endsWith(".json")) continue
            val spec = app.assets.open("$DIRECTORY/$name").use(ProtocolSpec::read)
            require(bundled.put(spec.filename, spec) == null)
        }
        val base = ProtocolSnapshot(bundled, emptyMap())
        val local = linkedMapOf<String, ProtocolSpec>()
        for (file in directory.listFiles().orEmpty().sortedBy { it.name }) {
            if (file.extension != "json" || local.size >= 128) continue
            try {
                val spec = file.inputStream().use(ProtocolSpec::read)
                require(file.name == spec.filename)
                base.validate(spec)
                local[file.name] = spec
            } catch (e: Exception) {
                Logs.w("Ignored invalid protocol template: " + file.name)
            }
        }
        return ProtocolSnapshot(bundled, local).also { cached = it }
    }

    @Synchronized
    fun install(spec: ProtocolSpec, previous: String?) {
        val state = snapshot()
        state.validate(spec)
        check(state.local[spec.filename]?.source == previous)
        val folder = directory
        check(folder.isDirectory || folder.mkdirs())
        val file = File(folder, spec.filename)
        val temp = File.createTempFile("import-", ".tmp", folder)
        try {
            FileOutputStream(temp).use {
                it.write(spec.source.toByteArray())
                it.fd.sync()
            }
            Os.rename(temp.absolutePath, file.absolutePath)
        } finally {
            temp.delete()
        }
        publish(ProtocolSnapshot(state.bundled, state.local + (spec.filename to spec)))
    }

    @Synchronized
    fun remove(spec: ProtocolSpec) {
        val state = snapshot()
        check(state.local[spec.filename] === spec)
        check(File(directory, spec.filename).delete())
        publish(ProtocolSnapshot(state.bundled, state.local - spec.filename))
    }

    private fun publish(state: ProtocolSnapshot) {
        cached = state
        revision.value++
    }
}
