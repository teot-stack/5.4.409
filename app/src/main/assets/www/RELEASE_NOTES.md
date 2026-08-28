# Río Pinto Coach v5.4.409

## Vista de carrera
- Valores de las tres tarjetas inferiores más grandes y centrados verticalmente.
- Reloj de etapa más grande.
- Tarjeta superior igualada en altura con las tarjetas inferiores.
- Velocidad Media se muestra con 1 decimal, exactamente igual que en Entrenamiento en curso.

## Sin cambios
- Sonidos y ganancias: idénticos a v5.4.408.
- Lógica de cadencia manual/AUTO: idéntica a v5.4.408.
- GPS, distancia, tiempo en movimiento y plan de entrenamiento: sin modificaciones.

## Historial previo
# Río Pinto Coach v5.4.408

Base directa: v5.4.407 funcional.

- Restaura los timbres históricos de cadencia y cambios de etapa (1100/720/900 Hz) manteniendo la ganancia nativa aumentada de v5.4.407.
- Vista de carrera: descripción de etapa a la izquierda y reloj de etapa táctil a la derecha, sincronizado con la vista principal.
- El reloj cambia a ámbar al mostrar tiempo restante.
- Se elimina la duración de la descripción de etapa para liberar espacio.
- Velocidad instantánea ligeramente reducida.
- Tarjetas inferiores compactadas aproximadamente 25 %.
- “Velocidad / Media” muestra dos decimales.
- Nueva tarjeta “Tiempo / total” con HH:MM:SS en blanco.
- Sin cambios en GPS, distancia, moving time, desnivel, prioridad de cadencia manual/AUTO ni audio focus de voz.

# Río Pinto Coach v5.4.407

Construida directamente desde v5.4.405. La v5.4.406 queda descartada.

- Cadencia manual con prioridad absoluta; AUTO conserva la programación del manual.
- Metrónomo y avisos sonoros trasladados al servicio Android nativo, con mayor volumen efectivo y continuidad independiente de WebView.
- Voz TTS a mayor nivel lógico y audio focus transitorio para mejorar inteligibilidad sobre Spotify.
- Máxima GPS final basada en la mayor muestra válida, sin aplicar el suavizado usado sólo para la velocidad instantánea.
- Normalización del diagnóstico para evitar `-0.00 km`.
- Sin cambios en distancia, tiempo en movimiento, velocidad media ni filtro de desnivel.

# Río Pinto Coach v5.4.405

- Velocidad instantánea: mediana de 3 muestras + EMA corto.
- Limitación de aceleraciones/deceleraciones visuales anómalas de una sola muestra.
- Diagnóstico GPS: máxima bruta y máxima filtrada por separado para comparación con Strava.
- Historial: exportación e importación JSON mediante selector de archivos Android.
- El respaldo conserva registros, FC, observaciones y diagnóstico GPS guardado.
- No se modifica la lógica de distancia, tiempo, pausas, gaps ni desnivel de v5.4.404.

# Río Pinto Coach Android v5.4.404

Versión de diagnóstico GPS para comparación controlada con Strava.

- Conserva el track GPS bruto de la sesión en almacenamiento interno.
- Marca muestras aceptadas/rechazadas, gaps y outliers.
- Un outlier imposible ya no reemplaza el ancla válida.
- Reprocesa distancia, desnivel, tiempos en movimiento/detenido y velocidad media al guardar.
- Muestra el diagnóstico GPS dentro del registro histórico sin alterar las métricas originales.
- Mantiene la velocidad retenida y atenuada durante pérdida temporal de GPS.

# Río Pinto Coach Android v5.4.400

Primera versión con núcleo Android nativo persistente para entrenamiento, GPS, voz y música.

# Río Pinto Coach v5.4.300

Versión consolidada previa a la migración Android. Recupera las mejoras de usabilidad seleccionadas sobre la arquitectura refactorizada 5.4.201, sin reintroducir los parches experimentales de la línea 5.5.x.

Incluye control musical persistente, AUTO de cadencia, Configuración desde Preparar, eliminación individual del historial, mejoras visuales de Acumulado/Vista Ciclista/Inicio, repetición de voz por toque, filtrado mejorado de desnivel positivo y protección global contra pull-to-refresh. Se eliminaron Demo e Inspección y se auditó la línea PWA completa.

# Río Pinto Coach v5.4.201

- Corrección de pantalla de arranque vacía/incompleta.
- La aplicación ejecuta un único bundle clásico generado desde los módulos refactorizados.
- Mantiene íntegramente las reglas de tiempo, distancia, velocidad promedio y recuperación GPS de v5.4.200.

# Río Pinto Coach 5.4.200

Esta versión unifica el criterio de registro de sesión: preparación y etapas cuentan como entrenamiento efectivo; las pausas no. La velocidad media se obtiene ahora de distancia acreditada dividida por tiempo acreditado. El GPS puede reconstruir en línea recta un tramo perdido al recuperar señal, siempre que el salto sea físicamente plausible.

# Río Pinto Coach 5.4.100

Refactor estructural profundo sobre la versión 5.4.000.

- Código dividido por responsabilidades: núcleo, plan, entrenamiento, GPS, audio/voz, música, configuración, historial y plataforma.
- Estado y utilidades comunes centralizados.
- Registro de eventos concentrado en funciones de inicialización explícitas.
- Ciclo de arranque simplificado y recuperación musical no bloqueante, conservando la conducta de la 5.4.000.
- Service Worker actualizado para cachear todos los módulos.
- Sin cambios intencionales en la interfaz ni en la lógica funcional del entrenamiento.

