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
