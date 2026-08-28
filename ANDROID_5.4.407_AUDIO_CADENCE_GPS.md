# Android v5.4.407 · Audio, cadencia y diagnóstico GPS

Base estricta: **v5.4.405**. No incorpora código de la v5.4.406.

## Cadencia
1. Si `cadenceOverride > 0`, ese valor se emite en todas las etapas, incluso si la fase tiene `metronome:false` o no prescribe cadencia.
2. Si Configuración está en `AUTO`, se usa la cadencia de la fase.
3. Si está en `AUTO` y la fase no prescribe cadencia, no se emite pulso.
4. En Android el pulso lo genera `NativeTrainingService`, no WebAudio, para conservar funcionamiento con WebView suspendida.

## Audio
- Avisos y cadencia usan `ToneGenerator` sobre `STREAM_MUSIC`, con ganancia efectiva reforzada.
- La voz TTS usa `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` y solicita `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, de modo que reproductores externos compatibles (por ejemplo Spotify) reduzcan temporalmente su nivel durante la locución.
- La PWA conserva WebAudio como fallback con ganancia superior a v5.4.405.

## GPS
- `maxFilteredSpeed` pasa a representar la máxima GPS válida tras exclusión de outliers físicamente imposibles; deja de usar la máxima del suavizado visual.
- `maxDisplaySpeed` conserva internamente la máxima suavizada para diagnóstico futuro.
- Diferencias absolutas menores a 0,005 km se normalizan a `0.00 km`.
- No se modifican distancia, moving time, velocidad media ni desnivel.
