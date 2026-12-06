package com.controllg.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.controllg.remote.Key
import com.controllg.remote.RemoteViewModel
import kotlin.math.roundToInt

// ------------------------------------------------------------------ Teclado

@Composable
fun KeyboardTab(vm: RemoteViewModel) {
    var text by rememberSaveable { mutableStateOf("") }

    fun send() {
        vm.sendText(text)
        text = ""
    }

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            "Selecciona un campo de texto en el televisor (buscador, usuario, etc.) y escribe aquí.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Texto para el televisor") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { send() }, enabled = text.isNotEmpty(), modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.Send, null)
                Spacer(Modifier.width(6.dp))
                Text("Enviar")
            }
            FilledTonalButton(onClick = vm::sendEnter, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardReturn, null)
                Spacer(Modifier.width(6.dp))
                Text("Enter")
            }
            FilledTonalButton(onClick = { vm.sendBackspace() }, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.Backspace, null)
                Spacer(Modifier.width(6.dp))
                Text("Borrar")
            }
        }
        Text(
            "Si el texto no aparece, el campo del TV no está activo: tócalo primero con OK o con el puntero.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ------------------------------------------------------------------ Puntero

@Composable
fun TouchpadTab(vm: RemoteViewModel) {
    val haptic = LocalHapticFeedback.current
    var speed by rememberSaveable { mutableFloatStateOf(1.5f) }
    // Acumuladores de fracciones para que los movimientos lentos no se pierdan.
    val acc = remember { FloatArray(3) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Superficie táctil: deslizar mueve el puntero, tocar hace clic.
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(KeySurface, RoundedCornerShape(20.dp))
                    .pointerInputTap {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        vm.pointerClick()
                    }
                    .pointerInputDrag { dx, dy ->
                        acc[0] += dx * speed
                        acc[1] += dy * speed
                        val ix = acc[0].toInt()
                        val iy = acc[1].toInt()
                        if (ix != 0 || iy != 0) {
                            acc[0] -= ix
                            acc[1] -= iy
                            vm.pointerMove(ix, iy)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Desliza para mover el puntero\nToca para hacer clic",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // Franja de desplazamiento vertical.
            Box(
                Modifier
                    .width(56.dp)
                    .fillMaxHeight()
                    .background(KeySurfaceHigh, RoundedCornerShape(20.dp))
                    .pointerInputVerticalDrag { dy ->
                        acc[2] += dy / 4f
                        val iy = acc[2].roundToInt()
                        if (iy != 0) {
                            acc[2] -= iy
                            vm.pointerScroll(-iy)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("⇕", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Velocidad", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(12.dp))
            Slider(value = speed, onValueChange = { speed = it }, valueRange = 0.5f..3f, modifier = Modifier.weight(1f))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteKey({ vm.press(Key.BACK) }, icon = Icons.AutoMirrored.Filled.ArrowBack, caption = "Atrás", size = 52.dp)
            RemoteKey({ vm.pointerClick() }, label = "Clic", caption = "OK", size = 52.dp, color = KeySurfaceHigh)
            RemoteKey({ vm.press(Key.HOME) }, icon = Icons.Default.Home, caption = "Inicio", size = 52.dp)
        }
        Spacer(Modifier.height(4.dp))
    }
}

// Pequeños envoltorios de gestos para mantener el layout legible.

private fun Modifier.pointerInputTap(onTap: () -> Unit) =
    this.pointerInput("tap") { detectTapGestures(onTap = { onTap() }) }

private fun Modifier.pointerInputDrag(onDrag: (Float, Float) -> Unit) =
    this.pointerInput("drag") {
        detectDragGestures { change, amount ->
            change.consume()
            onDrag(amount.x, amount.y)
        }
    }

private fun Modifier.pointerInputVerticalDrag(onDrag: (Float) -> Unit) =
    this.pointerInput("vdrag") {
        detectVerticalDragGestures { change, amount ->
            change.consume()
            onDrag(amount)
        }
    }
