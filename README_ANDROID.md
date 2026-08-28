# Río Pinto Coach Android — fuente v5.4.300

Este proyecto contiene la PWA v5.4.300 aprobada integrada en una aplicación Android WebView.

## Estado
- Fuente Android Studio preparada.
- No se incluye APK compilada porque el entorno de generación no dispone de Android SDK/Gradle/aapt2/d8/apksigner.
- Este wrapper todavía conserva las limitaciones de segundo plano de WebView. No debe considerarse la solución final para GPS, música y voz con pantalla bloqueada.

## Compilación
Abrir la carpeta raíz en Android Studio, permitir la sincronización de Gradle y ejecutar `Build > Build APK(s)`.

## Próxima capa nativa necesaria
Para resolver de forma robusta el funcionamiento con pantalla bloqueada debe incorporarse un Foreground Service de Android que sea autoridad sobre GPS/tiempo, más audio y TTS nativos.
