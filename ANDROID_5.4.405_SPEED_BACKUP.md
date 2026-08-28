# Android 5.4.405

Objetivo: afinar la velocidad instantánea a partir de la comparación real contra Strava y proteger el historial entre reinstalaciones.

## Velocidad
- Mediana móvil de 3 muestras fiables.
- EMA corto posterior.
- Límites de variación visual para picos aislados.
- Conserva velocidad retenida/atenuada durante pérdida GPS.
- No altera distancia, promedio, tiempo ni desnivel.
- El diagnóstico guarda máxima GPS bruta y máxima filtrada.

## Historial
- Exportar historial a JSON mediante ACTION_CREATE_DOCUMENT.
- Importar historial JSON mediante ACTION_OPEN_DOCUMENT.
- Importación por mezcla usando ID; los IDs existentes se actualizan.
- Incluye datos registrados, FC, observaciones y resumen diagnóstico GPS.
