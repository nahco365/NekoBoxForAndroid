package io.nekohasekai.sagernet.ui.protocol

import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.ui.compose.composePage
import kotlinx.coroutines.*

class ProtocolTemplatesActivity : ThemedActivity() {
    private var state by mutableStateOf<ProtocolSnapshot?>(null)
    private var preview by mutableStateOf<ProtocolSpec?>(null)
    private var removing by mutableStateOf<ProtocolSpec?>(null)
    private var busy by mutableStateOf(false)
    private var exportKey: String? = null
    private var reveal by mutableStateOf<String?>(null)

    private fun task(error: Int, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(this@ProtocolTemplatesActivity, error, Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task(R.string.protocol_invalid) {
            preview = withContext(Dispatchers.IO) {
                val spec = checkNotNull(contentResolver.openInputStream(uri)).use(ProtocolSpec::read)
                ProtocolCatalog.snapshot().validate(spec)
                spec
            }
        }
    }

    private val save = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val key = exportKey
        exportKey = null
        if (uri != null && key != null) task(R.string.action_export_err) {
            withContext(Dispatchers.IO) {
                val spec = ProtocolCatalog.snapshot().entries.single { it.filename == key }
                checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(spec.source.toByteArray()) }
            }
            Toast.makeText(this@ProtocolTemplatesActivity, R.string.action_export_msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("exportKey", exportKey)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportKey = savedInstanceState?.getString("exportKey")
        setContentView(R.layout.layout_compose_page)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.protocol_templates)
            setDisplayHomeAsUpEnabled(true)
        }
        lifecycleScope.launch {
            ProtocolCatalog.changes.collect {
                state = withContext(Dispatchers.IO) { ProtocolCatalog.snapshot() }
            }
        }
        window.decorView.composePage {
            val snapshot = state
            if (snapshot == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Templates(snapshot)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    @Composable
    private fun Templates(snapshot: ProtocolSnapshot) {
        val list = rememberLazyListState()
        val entries = remember(snapshot) { snapshot.entries.sortedBy { it.filename !in snapshot.local } }
        LaunchedEffect(snapshot, reveal) {
            val key = reveal ?: return@LaunchedEffect
            val index = entries.indexOfFirst { it.filename == key }
            if (index >= 0 && key in snapshot.local) {
                list.scrollToItem(index)
                reveal = null
            }
        }
        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Button(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), enabled = !busy,
                onClick = { task(R.string.file_manager_missing) { pick.launch(arrayOf("*/*")) } }) {
                Text(stringResource(R.string.protocol_confirm_import))
            }
            Text(stringResource(R.string.protocol_export_note), style = MaterialTheme.typography.bodySmall)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.filename }) { spec ->
                    val local = spec.filename in snapshot.local
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(ProtocolEditors.title(this@ProtocolTemplatesActivity, spec),
                                style = MaterialTheme.typography.titleMedium)
                            val location = stringResource(if (local) R.string.protocol_local else R.string.protocol_builtin)
                            val mode = stringResource(if (spec.editor == null) R.string.protocol_forms else R.string.protocol_native)
                            Text("$location  /  $mode  /  " + spec.type, style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.align(Alignment.End)) {
                                TextButton(enabled = !busy, onClick = {
                                    exportKey = spec.filename
                                    task(R.string.file_manager_missing) { save.launch(spec.filename) }
                                }) { Text(stringResource(R.string.action_export)) }
                                if (local) TextButton(enabled = !busy, onClick = { removing = spec }) {
                                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
        preview?.let { spec ->
            val previous = snapshot.local[spec.filename]
            val replacing = previous != null || spec.filename in snapshot.bundled
            AlertDialog(
                onDismissRequest = { preview = null },
                title = { Text(stringResource(if (replacing) R.string.protocol_replace else R.string.protocol_preview)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.protocol_note))
                        Text(spec.source, Modifier.padding(top = 12.dp), fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        preview = null
                        task(R.string.protocol_save_failed) {
                            state = withContext(Dispatchers.IO) {
                                ProtocolCatalog.install(spec, previous?.source)
                                ProtocolCatalog.snapshot()
                            }
                            reveal = spec.filename
                            Toast.makeText(this@ProtocolTemplatesActivity, R.string.action_import_msg,
                                Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(stringResource(if (replacing) R.string.protocol_replace else R.string.protocol_confirm_import)) }
                },
                dismissButton = { TextButton(onClick = { preview = null }) { Text(stringResource(android.R.string.cancel)) } }
            )
        }
        removing?.let { spec ->
            AlertDialog(
                onDismissRequest = { removing = null },
                title = { Text(ProtocolEditors.title(this, spec)) },
                text = { Text(stringResource(R.string.protocol_remove)) },
                confirmButton = {
                    TextButton(onClick = {
                        removing = null
                        task(R.string.protocol_save_failed) { withContext(Dispatchers.IO) { ProtocolCatalog.remove(spec) } }
                    }) { Text(stringResource(R.string.delete)) }
                },
                dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(android.R.string.cancel)) } }
            )
        }
    }
}
