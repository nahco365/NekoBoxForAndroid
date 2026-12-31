package io.nekohasekai.sagernet.ui.protocol

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.fmt.OpenVpnImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OpenVpnPicker(onImport: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val json = withContext(Dispatchers.IO) {
                    val text = checkNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val buffer = CharArray(8192)
                        buildString {
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(length + count <= 1024 * 1024)
                                append(buffer, 0, count)
                            }
                        }
                    }
                    OpenVpnImport.parse(text).toString()
                }
                onImport(json)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, R.string.openvpn_invalid, Toast.LENGTH_LONG).show()
            }
        }
    }
    OutlinedButton(onClick = { picker.launch("*/*") }) { Text(stringResource(R.string.openvpn_import)) }
}
