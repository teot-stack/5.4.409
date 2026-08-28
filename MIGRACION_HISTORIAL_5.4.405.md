# Migración del historial a v5.4.405

1. Intentar instalar v5.4.405 sobre v5.4.404 sin desinstalar.
2. Si Android acepta la actualización, el historial/localStorage permanece intacto.
3. Si Android rechaza la actualización por firma, no existe exportación en v5.4.404: registrar/capturar los valores actuales antes de desinstalar y recrear el entrenamiento con `+ AGREGAR REGISTRO` en v5.4.405.
4. Desde v5.4.405, usar `EXPORTAR HISTORIAL` antes de cualquier reinstalación y `IMPORTAR HISTORIAL` después. La importación mezcla por ID y conserva registros existentes.
5. El respaldo JSON incluye registros históricos y el resumen `gpsAnalysis`; no incluye el archivo bruto NDJSON de todas las muestras GPS.
