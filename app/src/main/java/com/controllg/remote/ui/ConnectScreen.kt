package com.controllg.remote.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.controllg.remote.SavedTv
import com.controllg.remote.core.ConnState
import com.controllg.remote.core.FoundTv

@Composable
fun ConnectScreen(
    state: ConnState,
    saved: SavedTv?,
    found: List<FoundTv>,
    scanning: Boolean,
    waking: Boolean,
    onScan: () -> Unit,
    onConnect: (host: String, name: String) -> Unit,
    onPowerOn: () -> Unit,
    onCancel: () -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var manualIp by rememberSaveable { mutableStateOf("") }
    val busy = state is ConnState.Connecting || state is ConnState.WaitingForPairing

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Control LG", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Conecta el teléfono a tu televisor LG webOS en la misma red Wi-Fi.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (saved != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Último televisor", style = MaterialTheme.typography.labelMedium)
                    Text("${saved.name}  ·  ${saved.host}", style = MaterialTheme.typography.titleMedium)
                    if (state is ConnState.Failed) {
                        Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { onConnect(saved.host, saved.name) }, enabled = !busy && !waking) {
                            Text("Conectar")
                        }
                        OutlinedButton(onClick = onPowerOn, enabled = !busy && !waking && saved.mac != null) {
                            if (waking) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.PowerSettingsNew, null, Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("Encender")
                        }
                        TextButton(onClick = onForget, enabled = !busy) { Text("Olvidar") }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Televisores en la red", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (scanning) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            } else {
                TextButton(onClick = onScan) {
                    Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Buscar")
                }
            }
        }

        if (found.isEmpty() && !scanning) {
            Text(
                "No se encontraron televisores. Verifica que el TV esté encendido, o escribe su IP abajo " +
                    "(en el TV: Configuración > General > Red > Estado de red).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        found.forEach { tv ->
            Card(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !busy) { onConnect(tv.host, tv.name) },
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Tv, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(tv.name, style = MaterialTheme.typography.titleMedium)
                        Text(tv.host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Text("Conectar por IP", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = manualIp,
                onValueChange = { manualIp = it.filter { c -> c.isDigit() || c == '.' } },
                label = { Text("Ej.: 192.168.1.50") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (manualIp.isNotBlank()) onConnect(manualIp, manualIp) }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            Button(onClick = { onConnect(manualIp, manualIp) }, enabled = manualIp.count { it == '.' } == 3 && !busy) {
                Text("Conectar")
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "La primera vez el televisor mostrará un aviso: acéptalo con el control remoto del TV. " +
                "Para poder encenderlo desde la app, activa en el TV \"Encender con Wi-Fi\" " +
                "(o \"LG Connect Apps\" / \"Mobile TV On\", según el modelo).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (busy) {
        val pairing = state is ConnState.WaitingForPairing
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } },
            icon = { if (pairing) Icon(Icons.Default.Tv, null) else CircularProgressIndicator() },
            title = { Text(if (pairing) "Acepta en el televisor" else "Conectando…") },
            text = {
                Text(
                    if (pairing) "En la pantalla del TV apareció una solicitud de conexión. Selecciona \"Aceptar\" con el control remoto del televisor."
                    else "Conectando con el televisor…",
                )
            },
        )
    }
}
