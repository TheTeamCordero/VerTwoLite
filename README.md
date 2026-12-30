# 🎬 Cine en Pareja
App Android para ver películas y series a distancia en pareja: burbuja flotante con micrófono, cámara y chat, y pausa/play sincronizado con cuenta regresiva. Ligera en datos.

## Uso
1. Ambos instalan la app y aceptan los permisos.
2. Uno toca **Crear sala** y comparte el código de 6 caracteres.
3. El otro toca **Unirme**, escribe el código y toca **Conectar**.
4. Abran Claro video y usen la burbuja 🎬: 🎤 mic, 🚫/📷 cámara, 💬 chat, ⏸/▶ sincronizar, ➖ ocultar, ✕ terminar.

Usen audífonos para evitar eco.

© The Team Cordero

## Rediseño v3
- **Tema claro y oscuro**: sigue al sistema por defecto; el botón ☀/🌙 (arriba a la derecha) lo fuerza y lo recuerda. La burbuja flotante usa el mismo tema.
- **Iconos propios** convertidos a vector (`res/drawable/ic_*_ink.xml` = contorno, `ic_*_fill.xml` = relleno lavanda). Se tiñen por código según el tema (ver `ui/Ui.kt`).
- **Cámara de la pareja con esquinas redondeadas** (22dp) y borde, con avatar de gatito cuando está apagada.
- Panel de la burbuja nuevo: cabecera, aviso de cuenta regresiva, cámara, chat en globos y barra de controles.
- Corazón 💜: envía un corazón a tu pareja (mensaje `HEART` por el canal de datos).
- Fuente opcional: copia `fredoka.ttf` a `app/src/main/res/font/` y se usa automáticamente.
- **Ventana redimensionable**: arrastra el tirador ⌟ de la esquina inferior izquierda del panel para hacerlo más pequeño o grande (se recuerda el tamaño).
- **Chat limpio**: los mensajes desaparecen solos a los 7 segundos y al cerrar el chat o el panel.

## v4.0 — estabilidad, ligereza y arquitectura
- **Arranque ligero**: el motor de WebRTC ya no se crea al abrir la app, solo al crear/unirse a una sala. La cámara de la pareja solo se decodifica mientras está encendida.
- **Burbuja**: nunca se sale de la pantalla (se limita al arrastrar, redimensionar y rotar); los toques fuera del panel siguen llegando a la película aunque el chat tenga el teclado abierto; los mensajes nuevos se ven junto a la burbuja cuando el panel está oculto; botones de 48 dp.
- **Cámara redondeada** con `RoundedMask` (no depende de `clipToOutline`, que falla con `SurfaceView`).
- **Conexión**: si no conecta en 45 s avisa; si se pierde la conexión el servicio se cierra solo; el estado "Reconectando…" se ve en la burbuja.
- **Permisos**: solo el micrófono y "mostrar sobre otras apps" son obligatorios; cámara y notificaciones son opcionales.
- **Arquitectura (SOLID)**: contratos en `domain/` (`CallControls`, `LinkStateSource`, `Handshake`, `SyncChannel`, `PlaybackSync`…), `WebRtcPeer` separado de `CameraSource`, chat en `ChatBuffer` (lógica pura), `OverlayController` solo gestiona la ventana.
- **APK liviano**: el workflow también genera `ParejaPlay-APK-liviano` (release con R8, firmado con llave de debug).

## v4.1
- **Volumen**: la voz de tu pareja ahora sale como multimedia (por el altavoz y con los botones de volumen normales), no como llamada (auricular, muy bajo). Barra "Volumen" en el panel: 0 a 6 veces, empieza en 50 %.
- **Vista tipo videollamada**: tu pareja arriba y tú abajo en dos recuadros con esquinas redondeadas.
- El tirador de tamaño ya no se solapa con el botón del micrófono.

## v4.2
- **Panel recortado de la burbuja**: la ventana flotante tomaba el ancho del círculo (el `LinearLayout` vertical da `MATCH_PARENT` de ancho por defecto a sus hijos) y cortaba el panel por la izquierda. Ahora el panel tiene medidas explícitas.

## v5.0 — pantalla compartida, sonidos y ajustes
- **Compartir pantalla** (botón del medio de la burbuja): transmite la pantalla en vivo con el sonido del celular. Los dos pueden transmitir a la vez: la pantalla de tu pareja arriba y la tuya abajo. Mientras alguien transmite, el panel se encoge solo.
- **Volumen independiente**: el receptor tiene dos barras, "Voz" y "Pantalla". La de pantalla se la pide al que transmite, que mezcla su sonido a ese nivel.
- **Micrófono silenciado**: ícono arriba a la derecha de cada recuadro, sincronizado entre los dos.
- **Sonidos** (SoundPool, respetan el modo silencio): entrar, salir, cuenta regresiva, play/pausa y corazón. Al colgar se avisa a la pareja (suena en los dos).
- **Ajustes** (antes y durante la llamada): tamaño de la burbuja (en vivo), calidad y sonido de la pantalla compartida, volumen de los sonidos y volúmenes iniciales.
- El sonido de la pantalla se engancha por reflexión: si la versión de WebRTC no lo permite, se transmite sin sonido y la app avisa.

## v5.1 — arreglos y revisión para producción
- **Cámara en negro / pantalla que no llegaba**: la app confundía qué video era la cámara y cuál la pantalla. Ahora los distingue por nombre y, si no viene, por orden de llegada.
- **Sonido de la pantalla**: ya no se mezcla con la voz. Viaja por su propio canal (AAC, 48 kbps) y se reproduce en el celular de quien recibe con su propio volumen. Excluye el sonido de la propia app para evitar ecos.
- **Gatito** con ojos de corazón al mandar/recibir un corazón; círculo pequeño por defecto.
- **Burbuja**: se pega al borde izquierdo o derecho (donde la sueltes), recuerda la altura y se adapta al girar el celular.
- **Play/Pausa real**: al terminar la cuenta regresiva se manda la orden al reproductor (YouTube, galería…). Se puede apagar en Ajustes.
- **Seguridad**: solo se aceptan las órdenes PAUSE/PLAY; los mensajes de la pareja se limpian y se limitan en tamaño y frecuencia; sin tráfico sin cifrar; sin pantallas de error con datos internos.
- **Publicación**: el workflow puede firmar con tu llave (secretos KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD) y genera el .aab para Play Store. Ver SEGURIDAD.md.

## v5.1.1 — parche de rotación
- Al girar el celular mientras se comparte pantalla, la captura ya no crea una segunda pantalla virtual (en Android 14 y 15 eso cerraba la app): se redimensiona la existente y, si algo falla, se detiene la transmisión limpiamente.
- El parche sobre el mezclador de audio ya no aplica: desde la v5.1 el sonido de la pantalla va por un canal aparte y el botón de silenciar solo afecta a la voz.
