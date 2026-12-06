# Control LG — control remoto Android para televisores LG webOS

App nativa (Kotlin + Jetpack Compose) que controla un televisor LG con webOS
(modelos 2014 en adelante) por Wi-Fi, en la misma red local.

## Funciones
- **Búsqueda automática** del televisor en la red (SSDP) o conexión por IP.
- **Emparejamiento**: la primera vez el TV pide confirmación; la clave queda guardada.
- **Control**: apagar, encender (Wake-on-LAN), flechas/OK, atrás, inicio, salir,
  ajustes, info, volumen, silencio, canales, reproducción, botones de colores, teclado numérico.
- Los **botones de volumen del teléfono** controlan el volumen del TV.
- **Apps**: lista de apps instaladas y favoritas (Netflix, YouTube, Prime Video, Disney+…).
- **Entradas**: HDMI, AV, TV en vivo.
- **Teclado**: escribir texto en buscadores/campos del TV.
- **Puntero**: touchpad tipo Magic Remote con clic y desplazamiento.

## Obtener el APK

### Opción A — Android Studio
1. Abrir la carpeta `LGRemote` en Android Studio (Ladybug 2024.2 o posterior).
2. Esperar la sincronización de Gradle.
3. Conectar el teléfono (depuración USB) y pulsar **Run**, o bien
   **Build > Build App Bundle(s) / APK(s) > Build APK(s)**.

### Opción B — GitHub Actions (sin instalar nada)
1. Subir esta carpeta a un repositorio de GitHub.
2. El flujo `.github/workflows/build-apk.yml` compila automáticamente.
3. En la pestaña **Actions** → la última ejecución → descargar `ControlLG-apk`.
4. Copiar `app-debug.apk` al teléfono e instalarlo (permitir "orígenes desconocidos").

### Opción C — línea de comandos
```
./gradlew assembleDebug      # requiere Android SDK (ANDROID_HOME)
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Configuración del televisor
- TV y teléfono en la **misma red Wi-Fi**.
- Para **encender** desde la app: en el TV activar *Configuración > General >
  Dispositivos > Encender con Wi-Fi* (en otros modelos: *LG Connect Apps* o
  *Mobile TV On*). Conéctate al menos una vez con el TV encendido para que la
  app guarde su dirección MAC.
- Si el TV no aparece en la búsqueda, ver su IP en *Configuración > General > Red*.
  Conviene fijar esa IP en el router (reserva DHCP).

## Detalles técnicos
- Protocolo SSAP de webOS por WebSocket: `wss://IP:3001` (firmware actual) con
  respaldo a `ws://IP:3000`. El TV usa certificado autofirmado, que se acepta
  sólo para esta conexión local.
- Si el firmware rechaza el manifiesto firmado, se reintenta sin firma.
- Botones y puntero viajan por el socket de entrada (`getPointerInputSocket`).
