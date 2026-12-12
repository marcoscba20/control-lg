package com.controllg.remote

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.controllg.remote.core.ConnState
import com.controllg.remote.ui.ConnectScreen
import com.controllg.remote.ui.RemoteScreen
import com.controllg.remote.ui.RemoteTheme

class MainActivity : ComponentActivity() {

    private val vm: RemoteViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RemoteTheme {
                val state by vm.connState.collectAsStateWithLifecycle()
                val saved by vm.savedTv.collectAsStateWithLifecycle()
                val found by vm.found.collectAsStateWithLifecycle()
                val scanning by vm.scanning.collectAsStateWithLifecycle()
                val waking by vm.waking.collectAsStateWithLifecycle()
                val apps by vm.apps.collectAsStateWithLifecycle()
                val inputs by vm.inputs.collectAsStateWithLifecycle()
                val brand by vm.brand.collectAsStateWithLifecycle()
                val savedTvs by vm.savedTvs.collectAsStateWithLifecycle()
                val snackbar = remember { SnackbarHostState() }

                LaunchedEffect(Unit) {
                    vm.messages.collect { snackbar.showSnackbar(it) }
                }

                if (state is ConnState.Connected) {
                    RemoteScreen(
                        vm = vm,
                        brand = brand,
                        tvName = saved?.name ?: (state as ConnState.Connected).host,
                        currentId = saved?.id,
                        savedTvs = savedTvs,
                        onSwitch = vm::switchTo,
                        onRename = vm::renameTv,
                        apps = apps,
                        inputs = inputs,
                        snackbar = snackbar,
                        onChangeTv = vm::changeTv,
                    )
                } else {
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbar) },
                        containerColor = MaterialTheme.colorScheme.background,
                    ) { padding ->
                        ConnectScreen(
                            state = state,
                            savedTvs = savedTvs,
                            current = saved,
                            found = found,
                            scanning = scanning,
                            waking = waking,
                            onScan = vm::scan,
                            onConnect = { host, name, b -> vm.connect(host, name, b) },
                            onConnectFound = vm::connectFound,
                            onConnectSaved = { vm.connectSaved(it) },
                            onSubmitCode = vm::submitPairingCode,
                            onPowerOn = { vm.powerOn(it) },
                            onCancel = vm::disconnect,
                            onRename = vm::renameTv,
                            onRemove = vm::removeTv,
                            modifier = Modifier.fillMaxSize().padding(padding),
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.reconnectIfNeeded()
    }

    /** Los botones de volumen del teléfono controlan el volumen del televisor. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (vm.connState.value is ConnState.Connected) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        vm.press(if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) Key.VOL_UP else Key.VOL_DOWN)
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
