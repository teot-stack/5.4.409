# Río Pinto Coach Android v5.4.301

## Corrección de `Failed to fetch`

La v5.4.300 cargaba la interfaz desde:

`file:///android_asset/www/index.html`

La PWA carga `data/entrenamiento.json` mediante `fetch()`. En Android WebView,
las peticiones `fetch()` desde un origen `file://` pueden fallar, mostrando
`Failed to fetch`.

La v5.4.301 usa `WebViewAssetLoader` de AndroidX y abre la aplicación desde:

`https://appassets.androidplatform.net/assets/www/index.html`

Ese origen HTTPS es local a la APK y permite que las rutas relativas y `fetch()`
funcionen como en la PWA.

## Qué no cambia

La PWA incluida sigue siendo la v5.4.300 aprobada. No se modificaron:
- entrenamiento,
- GPS,
- métricas,
- música,
- interfaz,
- estadísticas.

Sólo se corrigió el contenedor Android.

## Compilación en GitHub

Subir/reemplazar estos archivos en el repositorio y ejecutar:

Actions → Build Android APK → Run workflow

Artefacto esperado:

`RioPintoCoach-v5.4.301-debug-apk`
