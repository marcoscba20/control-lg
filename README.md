# Mi Casa — control remoto Android para los televisores de la casa (LG y TCL)

App nativa (Kotlin + Jetpack Compose) que controla por Wi-Fi, en la misma red local:
- televisores **LG con webOS** (modelos 2014 en adelante);
- televisores **TCL con Android TV / Google TV** (y otras marcas con Android TV:
  Sony, Philips, Xiaomi, Hisense, Chromecast con Google TV…).

## TCL / Android TV
- La búsqueda encuentra el TV automáticamente (mDNS), o se elige "TCL / Android TV" al conectar por IP.
- La primera vez el televisor muestra un **código de 6 caracteres**: se escribe en el teléfono.
- Funciones: control completo (flechas, OK, atrás, inicio, volumen, canales, reproducción,
  colores, números, entrada, encender/apagar), apps habituales (Netflix, YouTube,
  Prime Video, Disney+, Max, Spotify…) y teclado. El puntero y la lista de entradas son sólo para LG.
- Protocolo "Android TV Remote v2" (el de la app Google TV): TLS con certificado de
  cliente en los puertos 6467 (emparejamiento) y 6466 (control).

## Funciones
- **Varios televisores**: lista "Mis televisores" con nombre editable (Living, Dormitorio…);
  se cambia de uno a otro tocando el nombre del TV en la barra superior.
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
3. En la pestaña **Actions** → la última ejecución → descargar `MiCasa-apk`.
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
- **No hace falta fijar la IP en el router.** La app identifica cada televisor por su
  dirección MAC (y, en los LG, por el UUID que anuncia en la red), no por la IP.
  Si el router le da otra IP (por ejemplo, después de reiniciarse), la app lo busca
  sola en la red, lo reconoce y actualiza la IP guardada:
  - LG: por el UUID de SSDP y, al conectar, se confirma con la MAC (`connectionmanager/getinfo`).
  - Android TV / TCL: por la MAC que figura en el certificado del TV (se lee sin emparejar
    y sin mostrar nada en pantalla).
  - El encendido (Wake-on-LAN) usa la MAC por broadcast, así que funciona aunque la IP haya cambiado.
  - Si un TV ya guardado se vuelve a agregar desde la búsqueda, se une con el existente
    (no queda duplicado).

## Detalles técnicos
- Protocolo SSAP de webOS por WebSocket: `wss://IP:3001` (firmware actual) con
  respaldo a `ws://IP:3000`. El TV usa certificado autofirmado, que se acepta
  sólo para esta conexión local.
- Si el firmware rechaza el manifiesto firmado, se reintenta sin firma.
- Botones y puntero viajan por el socket de entrada (`getPointerInputSocket`).
