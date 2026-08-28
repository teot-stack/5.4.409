# Río Pinto Coach — compilación APK con GitHub Actions

Este proyecto corresponde a **Río Pinto Coach v5.4.300**.

## Subir al repositorio

Subí **el contenido de esta carpeta** a la raíz de tu repositorio GitHub. En la raíz deben quedar, entre otros:

- `settings.gradle`
- `build.gradle`
- `gradle.properties`
- `app/`
- `.github/workflows/build-apk.yml`

No subas una carpeta contenedora adicional si querés que el workflow funcione sin modificar rutas.

## Compilar la APK

1. Abrí el repositorio en GitHub.
2. Entrá en la pestaña **Actions**.
3. Seleccioná **Build Android APK**.
4. Pulsá **Run workflow** y confirmá.
5. Cuando la ejecución termine correctamente, abrila.
6. En la sección **Artifacts** descargá `RioPintoCoach-v5.4.300-debug-apk`.
7. Descomprimí el artefacto; dentro estará `RioPintoCoach-v5.4.300-debug.apk`.

La APK `debug` queda firmada automáticamente con la clave de depuración generada durante el build y puede instalarse manualmente en un teléfono Android.

## Qué hace el workflow

GitHub Actions:

1. descarga el repositorio;
2. prepara Java 17;
3. prepara Android SDK y API 35;
4. prepara Gradle 8.9;
5. ejecuta `gradle :app:assembleDebug`;
6. publica la APK como artefacto descargable.

El proyecto no depende del Gradle Wrapper para esta compilación cloud: GitHub instala Gradle 8.9 explícitamente en el workflow.

## Importante

Esta primera APK contiene la interfaz y lógica de la PWA v5.4.300 dentro de un WebView Android. Todavía no incorpora el futuro servicio nativo persistente para GPS, música y voz con pantalla bloqueada.
