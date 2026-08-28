# Río Pinto Coach Android v5.4.404

Versión orientada a comparación controlada con Strava.

## Cambios GPS
- Conserva cada muestra GPS nativa en NDJSON interno.
- Registra timestamp, coordenadas, precisión, altitud, precisión vertical, velocidad fiable, bearing, fase, pausa, gap y motivo de aceptación/rechazo.
- Un outlier geométricamente imposible ya no se convierte en ancla para el siguiente punto.
- Mantiene la velocidad retenida/atenuada de v5.4.402.
- Mantiene GPS_PROVIDER a ~1 Hz, sin NETWORK_PROVIDER.
- Mantiene distancia bloqueada durante pausa manual.
- Reprocesa el track al guardar el entrenamiento.
- Calcula distancia reprocesada, desnivel reprocesado, tiempo en movimiento/detenido/no clasificable, velocidad media en movimiento, máxima fiable, muestras, gaps y outliers.
- El diagnóstico se guarda dentro del registro histórico sin sustituir las métricas originales.

## Objetivo
Ejecutar Strava y Río Pinto Coach simultáneamente en la misma salida y comparar las métricas finales.
