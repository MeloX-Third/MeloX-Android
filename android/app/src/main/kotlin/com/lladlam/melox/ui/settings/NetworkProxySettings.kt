package com.lladlam.melox.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lladlam.melox.R
import com.lladlam.melox.core.network.*

@Composable
internal fun NetworkProxySettings(context: Context) {
    var stored by remember { mutableStateOf(MeloXProxy.read(context)) }
    var scope by remember { mutableStateOf(stored.scope) }
    var line by remember { mutableStateOf(stored.line) }
    var host by remember { mutableStateOf(stored.host) }
    var port by remember { mutableStateOf(stored.port.takeIf { it != 0 }?.toString().orEmpty()) }
    val manual = scope != ProxyScope.Direct && line != ProxyLine.System
    val address = remember(host, port) { ProxyPolicy.server(host, port) }
    val valid = !manual || address != null
    val draft = ProxyPolicy(scope, line, address?.first ?: stored.host, address?.second ?: stored.port)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.proxy_scope), style = MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {
            SettingsChoiceRow(stringResource(R.string.proxy_all), scope == ProxyScope.All) { scope = ProxyScope.All }
            SettingsChoiceRow(stringResource(R.string.proxy_only), scope == ProxyScope.MusicOnly) { scope = ProxyScope.MusicOnly }
            SettingsChoiceRow(stringResource(R.string.proxy_direct), scope == ProxyScope.Direct) { scope = ProxyScope.Direct }
        }
        if (scope != ProxyScope.Direct) {
            Text(stringResource(R.string.proxy_line), style = MaterialTheme.typography.titleMedium)
            Card(Modifier.fillMaxWidth()) {
                SettingsChoiceRow(stringResource(R.string.proxy_system), line == ProxyLine.System) { line = ProxyLine.System }
                SettingsChoiceRow("HTTP", line == ProxyLine.HTTP) { line = ProxyLine.HTTP }
                SettingsChoiceRow("SOCKS5", line == ProxyLine.SOCKS5) { line = ProxyLine.SOCKS5 }
            }
        }
        if (manual) {
            OutlinedTextField(host, { host = it.take(255) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.proxy_host)) }, placeholder = { Text("127.0.0.1") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(port, { port = it.filter { ch -> ch in '0'..'9' }.take(5) }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text(stringResource(R.string.proxy_port)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Text(stringResource(R.string.proxy_trust), style = MaterialTheme.typography.bodySmall)
            if (!valid && host.isNotEmpty() && port.isNotEmpty()) Text(stringResource(R.string.proxy_invalid), color = MaterialTheme.colorScheme.error)
        }
        Text(stringResource(R.string.proxy_help), style = MaterialTheme.typography.bodySmall)
        Button(onClick = { MeloXProxy.save(context, draft); stored = draft },
            enabled = valid && draft != stored, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.proxy_save))
        }
        if (stored != MeloXProxy.policy) Text(stringResource(R.string.proxy_restart), color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
    }
}
