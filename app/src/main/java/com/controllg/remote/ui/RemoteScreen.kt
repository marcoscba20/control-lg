package com.controllg.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.controllg.remote.RemoteViewModel
import com.controllg.remote.TvApp
import com.controllg.remote.TvInput

private enum class Tab(val label: String, val icon: ImageVector) {
    Control("Control", Icons.Default.SettingsRemote),
    Apps("Apps", Icons.Default.Apps),
    Inputs("Entradas", Icons.Default.Input),
    Keyboard("Teclado", Icons.Default.Keyboard),
    Touchpad("Puntero", Icons.Default.TouchApp),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    vm: RemoteViewModel,
    tvName: String,
    apps: List<TvApp>,
    inputs: List<TvInput>,
    snackbar: SnackbarHostState,
    onChangeTv: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(Color(0xFF4CAF50), CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Text(tvName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más opciones") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Desconectar") }, onClick = { menu = false; vm.disconnect() })
                        DropdownMenuItem(text = { Text("Cambiar de televisor") }, onClick = { menu = false; onChangeTv() })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon, null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (Tab.entries[tab]) {
                Tab.Control -> ControlTab(vm)
                Tab.Apps -> AppsTab(apps, onLaunch = vm::launchApp, onReload = vm::loadApps)
                Tab.Inputs -> InputsTab(inputs, onSwitch = vm::switchInput, onLiveTv = vm::liveTv, onReload = vm::loadInputs)
                Tab.Keyboard -> KeyboardTab(vm)
                Tab.Touchpad -> TouchpadTab(vm)
            }
        }
    }
}

// ------------------------------------------------------------------ Control

@Composable
private fun ControlTab(vm: RemoteViewModel) {
    var numbers by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            RemoteKey(vm::powerOff, icon = Icons.Default.PowerSettingsNew, caption = "Apagar", color = PowerRed)
            RemoteKey({ numbers = true }, icon = Icons.Default.Dialpad, caption = "Números")
            RemoteKey({ vm.button("INFO") }, icon = Icons.Default.Info, caption = "Info")
            RemoteKey({ vm.button("MENU") }, icon = Icons.Default.Settings, caption = "Ajustes")
        }

        DPad(onKey = vm::button)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteKey({ vm.button("BACK") }, icon = Icons.AutoMirrored.Filled.ArrowBack, caption = "Atrás")
            RemoteKey({ vm.button("HOME") }, icon = Icons.Default.Home, caption = "Inicio")
            RemoteKey({ vm.button("EXIT") }, label = "EXIT", caption = "Salir")
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Rocker("VOL", onUp = vm::volumeUp, onDown = vm::volumeDown)
            RemoteKey(vm::mute, icon = Icons.AutoMirrored.Filled.VolumeOff, caption = "Silencio")
            Rocker("CH", onUp = vm::channelUp, onDown = vm::channelDown)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteKey({ vm.button("REWIND") }, icon = Icons.Default.FastRewind, size = 48.dp)
            RemoteKey({ vm.button("PLAY") }, icon = Icons.Default.PlayArrow, size = 48.dp)
            RemoteKey({ vm.button("PAUSE") }, icon = Icons.Default.Pause, size = 48.dp)
            RemoteKey({ vm.button("STOP") }, icon = Icons.Default.Stop, size = 48.dp)
            RemoteKey({ vm.button("FASTFORWARD") }, icon = Icons.Default.FastForward, size = 48.dp)
        }

        Row(horizontalArrangement = Arrangement.Center) {
            ColorKey(Color(0xFFE53935), "Rojo") { vm.button("RED") }
            ColorKey(Color(0xFF43A047), "Verde") { vm.button("GREEN") }
            ColorKey(Color(0xFFFDD835), "Amarillo") { vm.button("YELLOW") }
            ColorKey(Color(0xFF1E88E5), "Azul") { vm.button("BLUE") }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (numbers) NumberPadDialog(onKey = vm::button, onDismiss = { numbers = false })
}

@Composable
private fun DPad(onKey: (String) -> Unit) {
    Box(
        Modifier
            .size(230.dp)
            .background(KeySurface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val arrow = 62.dp
        RemoteKey({ onKey("UP") }, Modifier.align(Alignment.TopCenter).padding(top = 6.dp), icon = Icons.Default.KeyboardArrowUp, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey("DOWN") }, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), icon = Icons.Default.KeyboardArrowDown, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey("LEFT") }, Modifier.align(Alignment.CenterStart).padding(start = 6.dp), icon = Icons.Default.KeyboardArrowLeft, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey("RIGHT") }, Modifier.align(Alignment.CenterEnd).padding(end = 6.dp), icon = Icons.Default.KeyboardArrowRight, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey("ENTER") }, label = "OK", size = 88.dp, color = KeySurfaceHigh)
    }
}

@Composable
private fun Rocker(label: String, onUp: () -> Unit, onDown: () -> Unit) {
    Column(
        Modifier.background(KeySurface, RoundedCornerShape(36.dp)).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RemoteKey(onUp, icon = Icons.Default.Add, color = Color.Transparent, caption = null)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        RemoteKey(onDown, icon = Icons.Default.Remove, color = Color.Transparent)
    }
}

@Composable
private fun NumberPadDialog(onKey: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        title = { Text("Números") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("-", "0", "LIST")).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { k ->
                            val name = when (k) { "-" -> "DASH"; else -> k }
                            RemoteKey({ onKey(name) }, label = if (k == "LIST") "Lista" else k, size = 58.dp)
                        }
                    }
                }
            }
        },
    )
}

// ------------------------------------------------------------------ Apps

@Composable
private fun AppsTab(apps: List<TvApp>, onLaunch: (String) -> Unit, onReload: () -> Unit) {
    if (apps.isEmpty()) {
        EmptyState("Cargando apps…", onReload)
        return
    }
    val favoriteIds = listOf(
        "netflix", "youtube.leanback.v4", "amazon", "com.disney.disneyplus-prod",
        "com.hbo.hbomax", "spotify-beehive", "com.webos.app.livetv", "com.webos.app.browser",
    )
    val favorites = favoriteIds.mapNotNull { id -> apps.firstOrNull { it.id == id } }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (favorites.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Favoritas") }
            items(favorites, key = { "fav_" + it.id }) { AppTile(it, highlight = true, onLaunch) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Todas las apps") }
        items(apps, key = { it.id }) { AppTile(it, highlight = false, onLaunch) }
    }
}

@Composable
private fun AppTile(app: TvApp, highlight: Boolean, onLaunch: (String) -> Unit) {
    TileButton(
        title = app.title,
        initial = app.title.firstOrNull()?.uppercase() ?: "?",
        accent = if (highlight) LgRed else KeySurfaceHigh,
        onClick = { onLaunch(app.id) },
    )
}

// ------------------------------------------------------------------ Entradas

@Composable
private fun InputsTab(inputs: List<TvInput>, onSwitch: (String) -> Unit, onLiveTv: () -> Unit, onReload: () -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { TileButton("TV en vivo", subtitle = "Antena / cable", icon = Icons.Default.LiveTv, accent = LgRed, onClick = onLiveTv) }
        items(inputs, key = { it.id }) { input ->
            TileButton(
                title = input.label,
                subtitle = if (input.connected) "Conectado" else "Sin señal",
                icon = Icons.Default.Input,
                accent = if (input.connected) KeySurfaceHigh else KeySurface,
                onClick = { onSwitch(input.id) },
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            TextButton(onClick = onReload) { Text("Actualizar lista") }
        }
    }
}

// ------------------------------------------------------------------ comunes

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun TileButton(
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    initial: String? = null,
    icon: ImageVector? = null,
    accent: Color = KeySurfaceHigh,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KeySurface)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RemoteKey(onClick, icon = icon, label = initial, size = 56.dp, shape = RoundedCornerShape(14.dp), color = accent, modifier = Modifier.padding(top = 10.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}

@Composable
private fun EmptyState(text: String, onReload: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onReload) { Text("Reintentar") }
    }
}
