package io.nekohasekai.sagernet.ui

import android.os.Bundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ui.compose.composePage
import kotlinx.coroutines.*
import libcore.Libcore

class StunActivity : ThemedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.layout_compose_page)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.stun_test)
            setDisplayHomeAsUpEnabled(true)
        }
        window.decorView.composePage {
            var server by rememberSaveable { mutableStateOf("stun.voipgate.com:3478") }
            var result by rememberSaveable { mutableStateOf("") }
            var error by rememberSaveable { mutableStateOf(false) }
            var busy by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), enabled = !busy,
                    singleLine = true, label = { Text(stringResource(R.string.nat_stun_server_hint)) })
                Button(enabled = !busy && server.isNotBlank(), onClick = {
                    val target = server.trim()
                    busy = true
                    result = ""
                    scope.launch {
                        try {
                            val response = withContext(Dispatchers.IO) { checkNotNull(Libcore.stunTest(target)) }
                            error = !response.success
                            result = response.text.orEmpty()
                        } catch (e: Exception) {
                            ensureActive()
                            error = true
                            result = e.readableMessage
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(stringResource(R.string.start)) }
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.stun_attest_loading))
                } else if (result.isNotEmpty()) {
                    Text(stringResource(if (error) R.string.error_title else R.string.nat_result_hint))
                    SelectionContainer {
                        Text(result, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
