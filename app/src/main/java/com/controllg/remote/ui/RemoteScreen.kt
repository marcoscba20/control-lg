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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Tv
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
import com.controllg.remote.Key
import com.controllg.remote.RemoteViewModel
import com.controllg.remote.SavedTv
import com.controllg.remote.core.Brand
import com.controllg.remote.TvApp
import com.controllg.remote.TvInput

private enum class Tab(val label: String, val icon: ImageVector, val lgOnly: Boolean = false) {
    Control("Control", Icons.Default.SettingsRemote),
    Apps("Apps", Icons.Default.Apps),
    Inputs("Entradas", Icons.Default.Input, lgOnly = true),
    Keyboard("Teclado", Icons.Default.Keyboard),
    Touchpad("Puntero", Icons.Default.TouchApp, lgOnly = true),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    vm: RemoteViewModel,
    brand: Brand,
    tvName: String,
    currentHost: String?,
    savedTvs: List<SavedTv>,
    onSwitch: (SavedTv) -> Unit,
    onRename: (host: String, name: String) -> Unit,
    apps: List<TvApp>,
    inputs: List<TvInput>,
    snackbar: SnackbarHostState,
    onChangeTv: () -> Unit,
) {
    val tabs = Tab.entries.filter { brand == Brand.LG || !it.lgOnly }
    var tab by rememberSaveable(brand) { mutableIntStateOf(0) }
    if (tab >= tabs.size) tab = 0
    var menu by remember { mutableStateOf(false) }
    var tvMenu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val current = savedTvs.firstOrNull { it.host == currentHost }

    if (renaming && current != null) {
        RenameDialog(current, onDismiss = { renaming = false }, onSave = { onRename(current.host, it); renaming = false })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    // Tocar el nombre abre la lista para cambiar de televisor.
                    Box {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { tvMenu = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(10.dp).background(Color(0xFF4CAF50), CircleShape))
                            Spacer(Modifier.width(10.dp))
                            Text(tvName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ArrowDropDown, "Cambiar de televisor")
                        }
                        DropdownMenu(expanded = tvMenu, onDismissRequest = { tvMenu = false }) {
                            savedTvs.forEach { tv ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(tv.name)
                                            Text(
                                                brandLabel(tv.brand),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            if (tv.host == currentHost) Icons.Default.CheckCircle else Icons.Default.Tv,
                                            null,
                                            tint = if (tv.host == currentHost) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = { tvMenu = false; onSwitch(tv) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Agregar televisor…") },
                                leadingIcon = { Icon(Icons.Default.Add, null) },
                                onClick = { tvMenu = false; onChangeTv() },
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más opciones") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Cambiar nombre") }, onClick = { menu = false; renaming = true })
                        DropdownMenuItem(text = { Text("Mis televisores") }, onClick = { menu = false; onChangeTv() })
                        DropdownMenuItem(text = { Text("Desconectar") }, onClick = { menu = false; vm.disconnect() })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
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
            when (tabs[tab]) {
                Tab.Control -> ControlTab(vm, brand)
                Tab.Apps -> AppsTab(apps, brand, onLaunch = vm::launchApp, onReload = vm::loadApps)
                Tab.Inputs -> InputsTab(inputs, onSwitch = vm::switchInput, onLiveTv = vm::liveTv, onReload = vm::loadInputs)
                Tab.Keyboard -> KeyboardTab(vm)
                Tab.Touchpad -> TouchpadTab(vm)
            }
        }
    }
}

// ------------------------------------------------------------------ Control

@Composable
private fun ControlTab(vm: RemoteViewModel, brand: Brand) {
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
            RemoteKey(
                vm::powerOff,
                icon = Icons.Default.PowerSettingsNew,
                caption = if (brand == Brand.LG) "Apagar" else "Encender/Apagar",
                color = PowerRed,
            )
            RemoteKey({ numbers = true }, icon = Icons.Default.Dialpad, caption = "Números")
            if (brand == Brand.LG) {
                RemoteKey({ vm.press(Key.INFO) }, icon = Icons.Default.Info, caption = "Info")
            } else {
                RemoteKey({ vm.press(Key.INPUT) }, icon = Icons.Default.Input, caption = "Entrada")
            }
            RemoteKey({ vm.press(Key.MENU) }, icon = Icons.Default.Settings, caption = "Ajustes")
        }

        DPad(onKey = vm::press)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteKey({ vm.press(Key.BACK) }, icon = Icons.AutoMirrored.Filled.ArrowBack, caption = "Atrás")
            RemoteKey({ vm.press(Key.HOME) }, icon = Icons.Default.Home, caption = "Inicio")
            RemoteKey({ vm.press(Key.EXIT) }, label = "EXIT", caption = "Salir")
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Rocker("VOL", onUp = { vm.press(Key.VOL_UP) }, onDown = { vm.press(Key.VOL_DOWN) })
            RemoteKey({ vm.press(Key.MUTE) }, icon = Icons.AutoMirrored.Filled.VolumeOff, caption = "Silencio")
            Rocker("CH", onUp = { vm.press(Key.CH_UP) }, onDown = { vm.press(Key.CH_DOWN) })
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteKey({ vm.press(Key.REWIND) }, icon = Icons.Default.FastRewind, size = 48.dp)
            RemoteKey({ vm.press(Key.PLAY) }, icon = Icons.Default.PlayArrow, size = 48.dp)
            RemoteKey({ vm.press(Key.PAUSE) }, icon = Icons.Default.Pause, size = 48.dp)
            RemoteKey({ vm.press(Key.STOP) }, icon = Icons.Default.Stop, size = 48.dp)
            RemoteKey({ vm.press(Key.FAST_FORWARD) }, icon = Icons.Default.FastForward, size = 48.dp)
        }

        Row(horizontalArrangement = Arrangement.Center) {
            ColorKey(Color(0xFFE53935), "Rojo") { vm.press(Key.RED) }
            ColorKey(Color(0xFF43A047), "Verde") { vm.press(Key.GREEN) }
            ColorKey(Color(0xFFFDD835), "Amarillo") { vm.press(Key.YELLOW) }
            ColorKey(Color(0xFF1E88E5), "Azul") { vm.press(Key.BLUE) }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (numbers) NumberPadDialog(onKey = vm::press, showExtras = brand == Brand.LG, onDismiss = { numbers = false })
}

@Composable
private fun DPad(onKey: (Key) -> Unit) {
    Box(
        Modifier
            .size(230.dp)
            .background(KeySurface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val arrow = 62.dp
        RemoteKey({ onKey(Key.UP) }, Modifier.align(Alignment.TopCenter).padding(top = 6.dp), icon = Icons.Default.KeyboardArrowUp, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey(Key.DOWN) }, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), icon = Icons.Default.KeyboardArrowDown, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey(Key.LEFT) }, Modifier.align(Alignment.CenterStart).padding(start = 6.dp), icon = Icons.Default.KeyboardArrowLeft, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey(Key.RIGHT) }, Modifier.align(Alignment.CenterEnd).padding(end = 6.dp), icon = Icons.Default.KeyboardArrowRight, size = arrow, color = Color.Transparent)
        RemoteKey({ onKey(Key.OK) }, label = "OK", size = 88.dp, color = KeySurfaceHigh)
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
private fun NumberPadDialog(onKey: (Key) -> Unit, showExtras: Boolean, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        title = { Text("Números") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                val last = if (showExtras) listOf("-", "0", "Lista") else listOf("0")
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), last).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { k ->
                            val key = when (k) { "-" -> Key.DASH; "Lista" -> Key.LIST; else -> Key.valueOf("D$k") }
                            RemoteKey({ onKey(key) }, label = k, size = 58.dp)
                        }
                    }
                }
            }
        },
    )
}

// ------------------------------------------------------------------ Apps

@Composable
private fun AppsTab(apps: List<TvApp>, brand: Brand, onLaunch: (String) -> Unit, onReload: () -> Unit) {
    if (apps.isEmpty()) {
        EmptyState("Cargando apps…", onReload)
        return
    }
    val favoriteIds = listOf(
        "netflix", "youtube.leanback.v4", "amazon", "com.disney.disneyplus-prod",
        "com.hbo.hbomax", "spotify-beehive", "com.webos.app.livetv", "com.webos.app.browser",
    )
    val favorites = if (brand == Brand.LG) favoriteIds.mapNotNull { id -> apps.firstOrNull { it.id == id } } else emptyList()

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
        item(span = { GridItemSpan(maxLineSpan) }) {
            SectionTitle(if (brand == Brand.LG) "Todas las apps" else "Apps (deben estar instaladas en el TV)")
        }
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
