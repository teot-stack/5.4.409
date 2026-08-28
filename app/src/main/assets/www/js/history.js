/**
 * Río Pinto Coach · Historial y progreso
 * v5.4.407 · Historial editable + diagnóstico GPS + respaldo/importación.
 */
import { $, cleanPhaseName, escapeHtml, formatClock, parseDurationSeconds, state } from "./core.js";
import { averageSessionHr, averageSessionSpeed } from "./metrics.js";

const RECORDS_KEY = "rpc.trainingRecords";

export function bindHistoryEvents() {
  $("#progressCard").addEventListener("click", openHistory);
  $("#historyList").addEventListener("click", handleHistoryListClick);
  $("#addHistoryRecord").addEventListener("click", () => openRecordEditor());
  $("#exportHistoryButton").addEventListener("click", exportHistoryBackup);
  $("#importHistoryButton").addEventListener("click", importHistoryBackup);
  $("#historyEditWeek").addEventListener("change", populateEditorDays);
  $("#historyEditForm").addEventListener("submit", saveEditedRecord);
  document.querySelectorAll("[data-close-history-edit]").forEach(button => button.addEventListener("click", () => $("#historyEditDialog").close()));
}

export function trainingRecords() {
  try {
    return JSON.parse(localStorage.getItem(RECORDS_KEY) || "[]");
  } catch {
    return [];
  }
}

function writeTrainingRecords(records) {
  localStorage.setItem(RECORDS_KEY, JSON.stringify(records));
}

function backupPayload() {
  return {
    format: "rio-pinto-coach-history",
    version: 1,
    appVersion: "5.4.409",
    exportedAt: new Date().toISOString(),
    records: trainingRecords(),
  };
}

function exportHistoryBackup(event) {
  event?.preventDefault?.();
  const records = trainingRecords();
  if (!records.length) {
    window.alert("Todavía no hay registros para exportar.");
    return;
  }
  const json = JSON.stringify(backupPayload(), null, 2);
  if (window.AndroidNative?.exportTrainingHistory) {
    window.AndroidNative.exportTrainingHistory(json);
    return;
  }
  const blob = new Blob([json], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = "RioPintoCoach-historial.json";
  document.body.append(anchor);
  anchor.click();
  anchor.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function importHistoryBackup(event) {
  event?.preventDefault?.();
  if (window.AndroidNative?.importTrainingHistory) {
    window.AndroidNative.importTrainingHistory();
    return;
  }
  window.alert("La importación directa de respaldo está disponible en la versión Android.");
}

function onBackupStatus(status, message) {
  if (message) window.alert(message);
}

function onImportPayload(text) {
  let parsed;
  try { parsed = JSON.parse(String(text || "")); } catch {
    window.alert("El archivo seleccionado no contiene un respaldo JSON válido.");
    return;
  }
  const incoming = Array.isArray(parsed) ? parsed : parsed?.records;
  if (!Array.isArray(incoming)) {
    window.alert("El archivo no contiene un historial de Río Pinto Coach reconocible.");
    return;
  }
  const valid = incoming.filter(record => record && typeof record === "object" && record.id);
  if (!valid.length) {
    window.alert("El respaldo no contiene registros válidos.");
    return;
  }
  const current = trainingRecords();
  const merged = new Map(current.map(record => [String(record.id), record]));
  valid.forEach(record => merged.set(String(record.id), record));
  const added = valid.filter(record => !current.some(existing => String(existing.id) === String(record.id))).length;
  const replaced = valid.length - added;
  const detail = replaced ? `; ${replaced} registro(s) con el mismo ID serán actualizados` : "";
  if (!window.confirm(`¿Importar ${valid.length} registro(s)? Se conservarán los registros actuales${detail}.`)) return;
  writeTrainingRecords([...merged.values()]);
  renderProgressCard();
  renderHistoryContents();
  window.alert(`Importación completa: ${added} agregado(s), ${replaced} actualizado(s).`);
}

window.RioPintoHistory = { onBackupStatus, onImportPayload };

export function totalPlannedTrainings() {
  return state.data?.weeks?.reduce((sum, week) => sum + Object.keys(week.days || {}).length, 0) || 0;
}

export function saveTrainingRecord() {
  const session = state.session;
  if (!session) return;

  let gpsAnalysis = null;
  if (session.nativeManaged && window.AndroidNative?.finalizeGpsAnalysis) {
    try {
      const parsed = JSON.parse(window.AndroidNative.finalizeGpsAnalysis() || "{}");
      if (Number(parsed.samples) > 0) gpsAnalysis = parsed;
    } catch (error) {
      console.warn("No se pudo finalizar el diagnóstico GPS", error);
    }
  }

  const avgSpeed = averageSessionSpeed(session);
  const avgHr = averageSessionHr(session);
  const completed = session.phaseResults
    .map((result, index) => ({
      ...result,
      index,
      name: cleanPhaseName(session.phases[index].name),
      planned: session.phases[index].durationSeconds,
    }))
    .filter(result => result.status === "completed");
  const completedSeconds = completed.reduce((sum, result) => sum + result.planned, 0);

  const record = {
    id: `${Date.now()}-${state.week.number}-${state.dayName}`,
    date: new Date().toISOString(),
    week: state.week.number,
    day: state.dayName,
    title: state.day.title,
    plannedDuration: session.plannedTotal,
    actualDuration: session.totalElapsed,
    completedDuration: completedSeconds,
    completion: session.plannedTotal
      ? Math.min(100, Math.round(completedSeconds / session.plannedTotal * 100))
      : 0,
    completedPhases: completed,
    completedPhaseCount: completed.length,
    skippedPhases: session.phaseResults.filter(result => result.status === "skipped").length,
    objectives: {
      zone: state.day.zone || "—",
      cadence: state.day.cadence || "Cadencia libre",
      distance: state.day.distance || "—",
      phases: session.phases.map(phase => ({
        name: cleanPhaseName(phase.name),
        duration: phase.duration,
        zone: phase.zone,
        cadence: phase.cadence,
        hr: phase.hr,
      })),
    },
    actual: {
      distance: Number(session.distance.toFixed(2)),
      avgSpeed: Number(avgSpeed.toFixed(1)),
      elevation: Math.round(session.elevation),
      avgHr: Math.round(avgHr) || 0,
      maxHr: 0,
    },
    observations: "",
    source: "automatic",
    gpsAnalysis,
  };

  const records = trainingRecords();
  records.push(record);
  writeTrainingRecords(records);
  renderProgressCard();
}

export function progressData() {
  const records = trainingRecords();
  const total = totalPlannedTrainings();
  const unique = new Set(
    records.filter(record => record.completion >= 100).map(record => `${record.week}-${record.day}`),
  ).size;
  const percent = total ? Math.min(100, Math.round(unique / total * 100)) : 0;
  return { records, total, unique, percent };
}

export function renderProgressCard() {
  if (!state.data || !$("#progressCard")) return;
  const data = progressData();
  $("#progressPercent").textContent = `${data.percent}%`;
  $("#progressSummary").textContent = `${data.unique} de ${data.total} entrenamientos`;
  $("#progressWeeks").textContent = `Plan de ${state.data.weeks.length} semanas`;
  $("#progressDonut").style.setProperty("--progress", data.percent);
}

function recordCompletedCount(record) {
  return Number.isFinite(Number(record.completedPhaseCount))
    ? Number(record.completedPhaseCount)
    : (record.completedPhases?.length || 0);
}

function renderGpsAnalysis(record) {
  const gps = record?.gpsAnalysis;
  if (!gps || Number(gps.samples) <= 0) return "";

  const recordedDistance = Number(gps.recordedDistance || 0);
  const correctedDistance = Number(gps.correctedDistance || 0);
  const rawDifference = Number(gps.distanceDifference ?? (correctedDistance - recordedDistance));
  const difference = Math.abs(rawDifference) < 0.005 ? 0 : rawDifference;
  const correctedElevation = Number(gps.correctedElevation || 0);
  const movingTime = Math.max(0, Number(gps.movingTime) || 0);
  const stoppedTime = Math.max(0, Number(gps.stoppedTime) || 0);
  const unclassifiedTime = Math.max(0, Number(gps.unclassifiedTime) || 0);
  const correctedAvgSpeed = Math.max(0, Number(gps.correctedAvgSpeed) || 0);
  const maxRawSpeed = Math.max(0, Number(gps.maxRawSpeed ?? gps.maxReliableSpeed) || 0);
  const maxFilteredSpeed = Math.max(0, Number(gps.maxFilteredSpeed ?? gps.maxReliableSpeed) || 0);

  return `
    <div class="history-gps-analysis">
      <h3>DIAGNÓSTICO GPS · COMPARACIÓN STRAVA</h3>
      <div class="history-gps-grid">
        <p>Distancia registrada: <strong>${recordedDistance.toFixed(2)} km</strong></p>
        <p>Distancia reprocesada: <strong>${correctedDistance.toFixed(2)} km</strong></p>
        <p>Diferencia: <strong>${difference > 0 ? "+" : ""}${difference.toFixed(2)} km</strong></p>
        <p>Velocidad media en movimiento: <strong>${correctedAvgSpeed.toFixed(1)} km/h</strong></p>
        <p>Velocidad máxima GPS bruta: <strong>${maxRawSpeed.toFixed(1)} km/h</strong></p>
        <p>Velocidad máxima filtrada: <strong>${maxFilteredSpeed.toFixed(1)} km/h</strong></p>
        <p>Desnivel reprocesado: <strong>+${Math.round(correctedElevation)} m</strong></p>
        <p>Tiempo en movimiento: <strong>${formatClock(movingTime, true)}</strong></p>
        <p>Tiempo detenido: <strong>${formatClock(stoppedTime, true)}</strong></p>
        ${unclassifiedTime > 0 ? `<p>Tiempo GPS no clasificable: <strong>${formatClock(unclassifiedTime, true)}</strong></p>` : ""}
        <p>Muestras GPS: <strong>${Number(gps.samples) || 0}</strong></p>
        <p>Aceptadas / rechazadas: <strong>${Number(gps.acceptedSamples) || 0} / ${Number(gps.rejectedSamples) || 0}</strong></p>
        <p>Gaps / outliers: <strong>${Number(gps.gaps) || 0} / ${Number(gps.outliers) || 0}</strong></p>
      </div>
    </div>`;
}

function renderHistoryContents() {
  const data = progressData();
  $("#historySummary").innerHTML = `
    <strong>${data.percent}% completado</strong>
    <span>${data.unique} de ${data.total} entrenamientos del plan</span>`;

  $("#historyList").innerHTML = data.records.length
    ? [...data.records].reverse().map(record => {
      const recordId = escapeHtml(record.id || "");
      const phaseCount = record.objectives?.phases?.length || 0;
      const observations = String(record.observations || "").trim();
      return `
        <details class="history-record">
          <summary>
            <span>Semana ${Number(record.week) || "—"} · ${escapeHtml(record.day || "—")}</span>
            <span class="history-summary-actions">
              <strong>${new Date(record.date).toLocaleDateString("es-AR")}</strong>
              <button class="history-edit" type="button" data-edit-record="${recordId}" aria-label="Editar este entrenamiento">✎</button>
              <button class="history-delete" type="button" data-delete-record="${recordId}" aria-label="Eliminar este entrenamiento">×</button>
            </span>
          </summary>
          <div class="history-columns">
            <section>
              <h3>OBJETIVOS</h3>
              <p>Duración: ${formatClock(record.plannedDuration, true)}</p>
              <p>Zona: ${escapeHtml(record.objectives?.zone || "—")}</p>
              <p>Cadencia: ${escapeHtml(record.objectives?.cadence || "Cadencia libre")}</p>
              <p>Distancia: ${escapeHtml(record.objectives?.distance || "—")}</p>
            </section>
            <section>
              <h3>REGISTRADO</h3>
              <p>Duración: ${formatClock(record.actualDuration, true)}</p>
              <p>Cumplimiento: ${Number(record.completion || 0)}%</p>
              <p>Etapas completadas: ${recordCompletedCount(record)}/${phaseCount}</p>
              <p>Etapas omitidas: ${Number(record.skippedPhases || 0)}</p>
              <p>Distancia: ${Number(record.actual?.distance || 0).toFixed(2)} km</p>
              <p>Velocidad media: ${Number(record.actual?.avgSpeed || 0).toFixed(1)} km/h</p>
              <p>Desnivel: +${Number(record.actual?.elevation || 0)} m</p>
              <p>FC media: ${Number(record.actual?.avgHr || 0) || "—"} ppm</p>
              <p>FC máxima: ${Number(record.actual?.maxHr || 0) || "—"} ppm</p>
            </section>
          </div>
          ${renderGpsAnalysis(record)}
          ${observations ? `<div class="history-observations"><h3>OBSERVACIONES</h3><p>${escapeHtml(observations)}</p></div>` : ""}
        </details>`;
    }).join("")
    : '<p class="empty-history">Todavía no hay entrenamientos guardados.</p>';
}

export function openHistory() {
  renderHistoryContents();
  $("#historyDialog").showModal();
}

function toDateInputValue(value) {
  const date = new Date(value || Date.now());
  if (Number.isNaN(date.getTime())) return "";
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60000);
  return local.toISOString().slice(0, 10);
}

function clockInput(seconds) {
  const total = Math.max(0, Math.round(Number(seconds) || 0));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  return [h, m, s].map(value => String(value).padStart(2, "0")).join(":");
}

function parseClockInput(text) {
  const value = String(text || "").trim();
  if (!value) return 0;
  if (/^\d+(?:[.,]\d+)?$/.test(value)) return Math.round(Number(value.replace(",", ".")) * 60);
  const parts = value.split(":").map(Number);
  if (parts.some(Number.isNaN) || parts.length < 2 || parts.length > 3) return NaN;
  const [h, m, s] = parts.length === 3 ? parts : [0, parts[0], parts[1]];
  if (m < 0 || m > 59 || s < 0 || s > 59 || h < 0) return NaN;
  return Math.round(h * 3600 + m * 60 + s);
}

function populateEditorWeeks(selectedWeek) {
  const weeks = state.data?.weeks || [];
  $("#historyEditWeek").innerHTML = weeks
    .map(week => `<option value="${week.number}">Semana ${week.number}</option>`)
    .join("");
  if (selectedWeek && weeks.some(week => Number(week.number) === Number(selectedWeek))) {
    $("#historyEditWeek").value = String(selectedWeek);
  }
}

function populateEditorDays(selectedDay) {
  const weekNumber = Number($("#historyEditWeek").value);
  const week = state.data?.weeks?.find(item => Number(item.number) === weekNumber);
  const days = Object.keys(week?.days || {});
  $("#historyEditDay").innerHTML = days
    .map(day => `<option value="${escapeHtml(day)}">${escapeHtml(day)}</option>`)
    .join("");
  if (selectedDay && days.includes(selectedDay)) $("#historyEditDay").value = selectedDay;
}

function planRecordData(weekNumber, dayName) {
  const week = state.data?.weeks?.find(item => Number(item.number) === Number(weekNumber));
  const day = week?.days?.[dayName];
  if (!day) return null;
  const phases = (day.phases || []).map(phase => ({
    name: cleanPhaseName(phase.name),
    duration: phase.duration,
    zone: phase.zone,
    cadence: phase.cadence,
    hr: phase.hr,
  }));
  const plannedDuration = phases.length
    ? phases.reduce((sum, phase) => sum + parseDurationSeconds(phase.duration), 0)
    : parseDurationSeconds(day.duration || "");
  return {
    title: day.title || `${dayName} · Semana ${weekNumber}`,
    plannedDuration,
    objectives: {
      zone: day.zone || "—",
      cadence: day.cadence || "Cadencia libre",
      distance: day.distance || "—",
      phases,
    },
  };
}

function openRecordEditor(record = null) {
  const isNew = !record;
  const selectedWeek = record?.week || state.week?.number || state.data?.weeks?.[0]?.number || 1;
  populateEditorWeeks(selectedWeek);
  populateEditorDays(record?.day || state.dayName);

  $("#historyEditTitle").textContent = isNew ? "AGREGAR REGISTRO" : "EDITAR REGISTRO";
  $("#historyEditId").value = record?.id || "";
  $("#historyEditDate").value = toDateInputValue(record?.date || new Date());
  $("#historyEditDuration").value = clockInput(record?.actualDuration || 0);
  $("#historyEditCompletion").value = Number(record?.completion ?? 100);
  $("#historyEditCompletedPhases").value = record ? recordCompletedCount(record) : "";
  $("#historyEditSkippedPhases").value = Number(record?.skippedPhases || 0);
  $("#historyEditDistance").value = Number(record?.actual?.distance || 0);
  $("#historyEditAvgSpeed").value = Number(record?.actual?.avgSpeed || 0);
  $("#historyEditElevation").value = Number(record?.actual?.elevation || 0);
  $("#historyEditAvgHr").value = Number(record?.actual?.avgHr || 0) || "";
  $("#historyEditMaxHr").value = Number(record?.actual?.maxHr || 0) || "";
  $("#historyEditObservations").value = record?.observations || "";
  $("#historyEditDialog").showModal();
}

function localDateToIso(dateText, previousDate) {
  if (!dateText) return previousDate || new Date().toISOString();
  const previous = new Date(previousDate || Date.now());
  const [year, month, day] = dateText.split("-").map(Number);
  const local = new Date(year, month - 1, day,
    Number.isNaN(previous.getTime()) ? 12 : previous.getHours(),
    Number.isNaN(previous.getTime()) ? 0 : previous.getMinutes(),
    Number.isNaN(previous.getTime()) ? 0 : previous.getSeconds());
  return local.toISOString();
}

function saveEditedRecord(event) {
  event.preventDefault();
  const records = trainingRecords();
  const id = $("#historyEditId").value;
  const existingIndex = id ? records.findIndex(record => record.id === id) : -1;
  const existing = existingIndex >= 0 ? records[existingIndex] : null;

  const actualDuration = parseClockInput($("#historyEditDuration").value);
  if (!Number.isFinite(actualDuration)) {
    window.alert("La duración debe escribirse como HH:MM:SS o en minutos.");
    return;
  }

  const week = Number($("#historyEditWeek").value);
  const day = $("#historyEditDay").value;
  const plan = planRecordData(week, day);
  if (!plan) {
    window.alert("No se encontró ese entrenamiento en el plan.");
    return;
  }

  const completion = Math.max(0, Math.min(100, Number($("#historyEditCompletion").value) || 0));
  const completedPhaseCount = Math.max(0, Math.min(
    plan.objectives.phases.length,
    Number($("#historyEditCompletedPhases").value) || 0,
  ));
  const skippedPhases = Math.max(0, Math.min(
    plan.objectives.phases.length,
    Number($("#historyEditSkippedPhases").value) || 0,
  ));

  const updated = {
    ...(existing || {}),
    id: existing?.id || `manual-${Date.now()}-${week}-${day}`,
    date: localDateToIso($("#historyEditDate").value, existing?.date),
    week,
    day,
    title: plan.title,
    plannedDuration: plan.plannedDuration,
    actualDuration,
    completedDuration: Math.round(plan.plannedDuration * completion / 100),
    completion,
    completedPhases: existing?.completedPhases || [],
    completedPhaseCount,
    skippedPhases,
    objectives: plan.objectives,
    actual: {
      distance: Math.max(0, Number($("#historyEditDistance").value) || 0),
      avgSpeed: Math.max(0, Number($("#historyEditAvgSpeed").value) || 0),
      elevation: Math.max(0, Math.round(Number($("#historyEditElevation").value) || 0)),
      avgHr: Math.max(0, Math.round(Number($("#historyEditAvgHr").value) || 0)),
      maxHr: Math.max(0, Math.round(Number($("#historyEditMaxHr").value) || 0)),
    },
    observations: $("#historyEditObservations").value.trim(),
    source: existing?.source || "manual",
    editedAt: new Date().toISOString(),
  };

  const action = existing ? "guardar los cambios de" : "agregar";
  const label = `Semana ${week} · ${day} (${new Date(updated.date).toLocaleDateString("es-AR")})`;
  if (!window.confirm(`¿Confirmás ${action} ${label}?`)) return;

  if (existingIndex >= 0) records[existingIndex] = updated;
  else records.push(updated);
  writeTrainingRecords(records);
  $("#historyEditDialog").close();
  renderProgressCard();
  renderHistoryContents();
}

export function handleHistoryListClick(event) {
  const editButton = event.target.closest("button[data-edit-record]");
  if (editButton) {
    event.preventDefault();
    event.stopPropagation();
    const record = trainingRecords().find(item => item.id === editButton.dataset.editRecord);
    if (record) openRecordEditor(record);
    return;
  }

  const button = event.target.closest("button[data-delete-record]");
  if (!button) return;

  event.preventDefault();
  event.stopPropagation();
  const id = button.dataset.deleteRecord;
  if (!id) return;

  const record = trainingRecords().find(item => item.id === id);
  const label = record
    ? `Semana ${record.week} · ${record.day} (${new Date(record.date).toLocaleDateString("es-AR")})`
    : "este entrenamiento";

  if (!window.confirm(`¿Eliminar ${label} del historial?`)) return;

  const records = trainingRecords().filter(item => item.id !== id);
  writeTrainingRecords(records);
  renderProgressCard();
  renderHistoryContents();
}
