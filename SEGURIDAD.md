# Revisión de seguridad y calidad — v5.1

## Qué se revisó y qué se corrigió
| Tema | Hallazgo | Estado |
|---|---|---|
| Órdenes de la pareja | Cualquier texto que llegara como "SYNC" se trataba como play. | Corregido: solo PAUSE y PLAY. |
| Mensajes de la pareja | Sin límite de frecuencia ni de tamaño en el canal de sonido; el chat no filtraba caracteres de control. | Corregido: máx. 60 mensajes/s, tamaños acotados, chat limpio y de 200 caracteres. |
| Pantalla de error | Mostraba el detalle técnico interno. | Corregido: mensaje corto y genérico. |
| Tráfico | Sin declaración explícita. | `usesCleartextTraffic=false`: todo va cifrado (ntfy por HTTPS, WebRTC cifrado). |
| Copias de seguridad | — | `allowBackup=false` (ya estaba). |
| Componentes expuestos | — | Solo la pantalla principal es visible desde fuera; el servicio y la pantalla de permiso de captura no. |
| Eco / realimentación del sonido | El sonido de la pantalla compartida podía recapturar la voz de la pareja. | Corregido: se excluye el sonido de la propia app. |
| Liberación de recursos | Cámara, captura de pantalla, audio y canales deben cerrarse al colgar. | Se cierran en `close()` y al destruir el servicio. |
| Firma de la app | El APK liviano se firmaba con la llave de pruebas. | Ahora puede firmarse con tu llave (ver abajo). |
| GitHub Actions | Permisos por defecto amplios. | `permissions: contents: read`. |
| Librerías | No se pueden revisar vulnerabilidades sin internet. | Se agregó Dependabot (avisos semanales). |

## Riesgos que siguen existiendo (hay que conocerlos)
1. **El código de sala tiene 6 caracteres** (≈ 887 millones de combinaciones) y se usa para encontrar el "buzón" en ntfy.sh. Es razonable para uso entre dos personas, pero no es secreto fuerte. Si alguien adivina un código vigente podría intentar unirse antes que tu pareja. Mejora posible: códigos de 8 caracteres.
2. **Direcciones IP**: para conectar, los dos celulares intercambian sus direcciones de red a través de ntfy.sh y de los servidores STUN de Google. Hay que decirlo en la política de privacidad.
3. **Sin servidor TURN**: con algunas redes móviles muy restrictivas la conexión directa puede fallar. Solución: contratar un servidor TURN.
4. **Versión de la librería de video**: `stream-webrtc-android 1.1.1`. Conviene actualizarla cuando haya una versión estable más nueva (Dependabot avisará).
5. **Contenido protegido**: algunas apps (por ejemplo, plataformas con protección de copia) bloquean la captura de su sonido o su imagen. Eso lo decide la otra app.

## Antes de publicar en Play Store
1. Crear una **llave de firma propia** y guardarla en un lugar seguro (si se pierde, no se puede actualizar la app).
2. Guardar en GitHub (Settings → Secrets → Actions): `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. El workflow firma solo y genera el `.aab`.
3. Escribir una **política de privacidad** (micrófono, cámara, pantalla, direcciones IP, no se guarda nada en servidores propios).
4. En la ficha de Play: justificar los permisos de **micrófono, cámara, captura de pantalla, "mostrar sobre otras apps" y servicio en primer plano**.
5. Probar con dos celulares distintos, con y sin Wi-Fi, y con la pantalla girada.
