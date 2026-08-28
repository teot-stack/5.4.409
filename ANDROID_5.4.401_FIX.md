# Río Pinto Coach Android v5.4.401

Hotfix de GPS y estado visual de música.

- Métricas basadas exclusivamente en GPS, sin NETWORK_PROVIDER.
- Rechazo de posiciones con precisión >30 m.
- Velocidad GPS plausible máxima 90 km/h y filtro de precisión de velocidad.
- Confirmación persistente de movimiento antes de acreditar distancia.
- Sin distancia ni desnivel por deriva estando detenido.
- Desnivel sólo sobre segmentos realmente acreditados y con precisión vertical aceptable.
- Reconstrucción recta tras pérdida de GPS sin límite temporal, con validación de plausibilidad.
- Velocidad instantánea sigue visible durante pausa.
- Botón música refleja inmediatamente Play/Pausa y restaura su estado desde el servicio nativo.
