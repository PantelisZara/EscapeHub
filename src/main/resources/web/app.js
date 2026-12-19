const room = document.querySelector('#engine-dialog');
const openRoom = document.querySelector('#open-engine');
const controls = [...document.querySelectorAll('[data-action]')];
const feedback = document.querySelector('#feedback');
const connection = document.querySelector('#connection');
const reconnect = document.querySelector('#reconnect');
const roomReconnect = document.querySelector('#room-reconnect');
const lobby = document.querySelector('#lobby');
const roomForm = document.querySelector('#room-form');
const enterRoom = document.querySelector('#enter-room');
const lobbySaved = document.querySelector('#lobby-saved');
const newShift = document.querySelector('#new-shift');
const lobbyFeedback = document.querySelector('#lobby-feedback');
const roomDetails = document.querySelector('#room-details');
const roomPlayers = document.querySelector('#room-players');
const missionCompletion = document.querySelector('#mission-completion');
const completionDate = new Intl.DateTimeFormat('el-GR', { dateStyle: 'medium', timeStyle: 'medium' });
const missionQuery = location.search.startsWith('?mission=') ? location.search : '';
const enginePath = '/api/engine-room';
const lighthouseGlow = document.querySelector('#lighthouse-glow');
const lantern = document.querySelector('#lantern-dialog');
const openLantern = document.querySelector('#open-lantern');
const closeLantern = document.querySelector('#close-lantern');
const lanternForm = document.querySelector('#lantern-form');
const lanternControls = document.querySelector('#lantern-controls');
const lanternReconnect = document.querySelector('#lantern-reconnect');
const archivePath = '/api/archive';
const archive = document.querySelector('#archive-dialog');
const openArchive = document.querySelector('#open-archive');
const closeArchive = document.querySelector('#close-archive');
const archiveAnswer = document.querySelector('#archive-answer');
const archiveForm = document.querySelector('#archive-form');
const retryMessage = 'Το σύστημα κλείδωσε προσωρινά. Περίμενε λίγο και ξαναδοκίμασε.';
const submitMarker = document.querySelector('#submit-marker');
const archiveReconnect = document.querySelector('#archive-reconnect');
const radioPath = '/api/radio';
const radio = document.querySelector('#radio-dialog');
const openRadio = document.querySelector('#open-radio');
const radioForm = document.querySelector('#radio-form');
const partnerSignal = document.querySelector('#partner-signal');
const submitSignal = document.querySelector('#submit-signal');
const radioReconnect = document.querySelector('#radio-reconnect');

let state = null;
let archiveClue = null;
let archiveError = 0;
let lanternError = 0;
let radioState = null;
let radioError = 0;
let lobbyState = null;
let checked = false;
let online = false;
let busy = false;
let pendingRefresh = null;

openRoom.addEventListener('click', () => room.showModal());
document.querySelector('#close-engine').addEventListener('click', () => room.close());
document.querySelector('#return-island').addEventListener('click', () => room.close());
openLantern.addEventListener('click', () => lantern.showModal());
closeLantern.addEventListener('click', () => lantern.close());
lanternReconnect.addEventListener('click', refresh);
lanternForm.addEventListener('input', () => {
  lanternError = 0;
  renderLantern();
});
openArchive.addEventListener('click', () => {
  archive.showModal();
  refresh();
});
closeArchive.addEventListener('click', () => archive.close());
archiveReconnect.addEventListener('click', refresh);
archiveForm.addEventListener('input', () => {
  archiveError = 0;
  renderArchive();
});
openRadio.addEventListener('click', () => {
  radio.showModal();
  refresh();
});
document.querySelector('#close-radio').addEventListener('click', () => radio.close());
radioReconnect.addEventListener('click', refresh);

function writeText(element, text) {
  if (element.textContent !== text) element.textContent = text;
}

function render() {
  lobby.hidden = !checked || !!state;
  roomDetails.hidden = !state;
  enterRoom.disabled = busy;
  newShift.disabled = busy;
  if (!state && checked && lobbyState) {
    if (!lobbyState.inTeam) {
      lobbySaved.hidden = true;
      enterRoom.hidden = true;
      newShift.hidden = true;
      writeText(lobbyFeedback, 'Δημιούργησε ή μπες σε ομάδα για να παίξεις.');
    } else if (!lobbyState.roomActive && !lobbyState.isHost) {
      enterRoom.hidden = true;
      newShift.hidden = true;
      lobbySaved.hidden = !lobbyState.hasSavedProgress;
      if (lobbyState.hasSavedProgress) {
        writeText(lobbySaved, `Αποθηκευμένη πρόοδος: ${lobbyState.savedFindings} από 3 ευρήματα`);
        writeText(lobbyFeedback, 'Περιμένεις τον δημιουργό της ομάδας να συνεχίσει τη βάρδια.');
      } else {
        writeText(lobbyFeedback, 'Περιμένεις τον δημιουργό της ομάδας να ξεκινήσει τη βάρδια.');
      }
    } else if (!lobbyState.roomActive && lobbyState.isHost && lobbyState.hasSavedProgress) {
      lobbySaved.hidden = false;
      writeText(lobbySaved, `Αποθηκευμένη πρόοδος: ${lobbyState.savedFindings} από 3 ευρήματα`);
      enterRoom.hidden = false;
      writeText(enterRoom, 'Συνέχεια βάρδιας');
      newShift.hidden = false;
      if (!lobbyFeedback.textContent.startsWith('Δεν ')) writeText(lobbyFeedback, '');
    } else {
      lobbySaved.hidden = true;
      newShift.hidden = true;
      enterRoom.hidden = false;
      writeText(enterRoom, lobbyState.roomActive ? 'Μπες στη βάρδια' : 'Παίξε με την ομάδα σου');
      if (!lobbyFeedback.textContent.startsWith('Δεν ') && !lobbyFeedback.textContent.startsWith('Η ')) {
        writeText(lobbyFeedback, '');
      }
    }
  }
  openRoom.disabled = !online || !state;
  openArchive.disabled = !online || !state;
  openRadio.disabled = !online || !state;
  if (state) {
    writeText(roomPlayers, `${state.players.length} από 2 παίκτες · ${state.players.join(' · ')}`);
  }

  const steps = state?.steps ?? 0;
  const operator = state?.seat === 0;
  document.querySelector('#engine-console').hidden = !operator;
  writeText(document.querySelector('#engine-manual'), operator
    ? 'Διάβασε τις ενδείξεις στον συμπαίκτη σου. Εκείνος έχει το εγχειρίδιο για κάθε κατάσταση.'
    : state?.manual ?? '');
  writeText(document.querySelector('#engine-reading'),
    ['Πίεση μηδέν', 'Στάθμη χαμηλή', 'Ροή σταθερή', 'Τάση σταθερή', 'Δίκτυο ενεργό'][steps]);
  const solved = state?.solved ?? false;
  controls.forEach(button => {
    button.disabled = busy || !online || !operator || state?.players.length !== 2 || solved;
  });
  document.querySelectorAll('#signal-lights i').forEach((light, index) => light.classList.toggle('on', index < steps));
  document.querySelector('#signal-lights').setAttribute('aria-label', `${steps} από 4 μηχανισμούς ενεργοί`);
  writeText(document.querySelector('#engine-label'), solved ? 'Έτοιμο' : 'Ερεύνησε');
  document.querySelector('#power-finding').classList.toggle('empty', !solved);
  writeText(document.querySelector('#power-value'), solved ? `${state.power} V` : 'Δεν βρέθηκε ακόμη');
  writeText(document.querySelector('#power-display'), solved ? `${state.power} V` : '— V');
  const message = state?.message;
  const setting = state?.setting;
  writeText(document.querySelector('#progress'), `${Number(solved) + Number(!!message) + Number(!!setting)} από 3 ευρήματα`);
  document.querySelector('#location-finding').classList.toggle('empty', !setting);
  writeText(document.querySelector('#location-value'), setting ? `Θέση ${setting}` : 'Δεν βρέθηκε ακόμη');
  writeText(document.querySelector('#archive-label'), setting ? 'Ρύθμιση βρέθηκε' : 'Ερεύνησε');
  document.querySelector('#message-finding').classList.toggle('empty', !message);
  writeText(document.querySelector('#message-value'), message ?? 'Δεν βρέθηκε ακόμη');
  writeText(document.querySelector('#radio-label'), message ? 'Μήνυμα βρέθηκε' : 'Ερεύνησε');
  renderRadio();
  renderArchive();
  renderLantern();
  renderCompletion(state?.completion);
  const running = document.querySelector('#running-light');
  writeText(running, solved ? 'Σε λειτουργία' : 'Εκτός λειτουργίας');
  running.classList.toggle('on', solved);
  document.querySelector('#return-island').hidden = !solved;
}

function renderCompletion(completion) {
  if (!completion) {
    writeText(missionCompletion, '');
    return;
  }
  const { completedAt, durationSeconds } = completion;
  const hours = Math.floor(durationSeconds / 3600);
  const minutes = Math.floor(durationSeconds / 60) % 60;
  const seconds = durationSeconds % 60;
  const duration = [hours, minutes, seconds].map(part => String(part).padStart(2, '0')).join(':');
  writeText(missionCompletion, `Ολοκλήρωση βάρδιας ${completionDate.format(new Date(completedAt))} · Διάρκεια ${duration}`);
}

function renderLantern() {
  const ready = !!state?.lanternReady;
  const lit = !!state?.lanternLit;
  const confirmed = !!state?.lanternConfirmed;
  openLantern.disabled = !online || !ready;
  openLantern.classList.toggle('lit', lit);
  lighthouseGlow.classList.toggle('lit', lit);
  lanternControls.disabled = !online || !ready || busy || confirmed;
  lanternControls.hidden = confirmed;
  lanternReconnect.hidden = online;
  writeText(document.querySelector('#lantern-label'), lit ? 'Αναμμένο' : confirmed ? 'Σε αναμονή' : ready ? 'Έτοιμο' : 'Κλειδωμένο');
  writeText(document.querySelector('#lighthouse-status'), lit ? 'Ο φάρος άναψε!' : 'Ο φάρος έσβησε.');
  writeText(document.querySelector('#lantern-location'), state?.setting ? `Θέση ${state.setting}` : '');
  writeText(document.querySelector('#lantern-power'), state?.power ? `${state.power} V` : '');
  writeText(document.querySelector('#lantern-message'), state?.message ?? '');
  writeText(document.querySelector('#lantern-feedback'), !online ? 'Χάθηκε η σύνδεση με τον φάρο.'
    : lit ? 'Ο φάρος άναψε! Το σήμα μεταδόθηκε.'
    : confirmed ? 'Η επιβεβαίωσή σου καταγράφηκε. Περιμένεις τον συμπαίκτη σου.'
    : lanternError === 429 ? retryMessage
    : lanternError === 422 ? 'Κάποιο εύρημα δεν ταιριάζει. Έλεγξε το σημειωματάριο και περίμενε λίγο.'
    : state?.partnerLanternConfirmed ? 'Ο συμπαίκτης σου επιβεβαίωσε. Καταχώρισε και εσύ τα ευρήματα.'
    : 'Καταχωρίστε και οι δύο τα τρία κοινά ευρήματα.');
}

const archiveSearch = document.querySelector('#archive-search');
const wikidataDialog = document.querySelector('#wikidata-dialog');
const wikidataFrame = document.querySelector('#wikidata-frame');
archiveSearch.addEventListener('click', () => {
  if (!wikidataFrame.hasAttribute('src')) {
    wikidataFrame.src = 'https://www.wikidata.org/wiki/Special:Search';
  }
  wikidataDialog.showModal();
});
document.querySelector('#close-wikidata').addEventListener('click', () => wikidataDialog.close());
wikidataDialog.addEventListener('close', () => {
  if (!archiveAnswer.disabled) archiveAnswer.focus();
});

const archiveReport = document.querySelector('#archive-report');
const archiveHours = document.querySelector('#archive-hours');
const archiveCompass = document.querySelector('#archive-compass');

function renderArchive() {
  const researcher = state?.seat === 1;
  const identified = !!archiveClue?.identified;
  const showForm = !!archiveClue && !state?.setting && researcher !== identified;
  archiveForm.hidden = !showForm;
  archiveAnswer.disabled = !showForm || !online || busy || state?.players.length !== 2;
  archiveAnswer.inputMode = researcher ? 'text' : 'numeric';
  archiveAnswer.pattern = researcher ? '[Qq][1-9][0-9]{0,15}' : '[1-8]';
  archiveAnswer.maxLength = researcher ? 17 : 1;
  writeText(document.querySelector('#archive-answer-label'), researcher ? 'Αναγνωριστικό Wikidata (Q…)' : 'Θέση του φάρου (1–8)');
  submitMarker.disabled = archiveAnswer.disabled || !archiveAnswer.value.trim();
  writeText(submitMarker, researcher ? 'Άνοιξε το δελτίο' : 'Καταχώρισε τη ρύθμιση');
  archiveSearch.hidden = !researcher || identified;
  archiveReport.hidden = !researcher || !archiveClue?.report.length;
  archiveCompass.hidden = researcher || !archiveClue?.directions.length;
  archiveReconnect.hidden = online;
  writeText(document.querySelector('#archive-role'), researcher ? 'Αρχείο καταγραφών' : 'Βιβλίο βάρδιας');
  writeText(document.querySelector('#archive-instructions'), researcher
    ? 'Ο συμπαίκτης σου έχει τον τίτλο της εγγραφής και το χρονικό παράθυρο που σας ενδιαφέρει.'
    : archiveClue?.window ? `Το σήμα χάθηκε στη δυνατότερη ριπή μεταξύ ${archiveClue.window}. Η διεύθυνση του ανέμου την ίδια ώρα ορίζει τη θέση του φάρου.` : '');
  writeText(document.querySelector('#archive-title-clue'), archiveClue?.title ?? '');
  writeText(document.querySelector('#archive-window'), !researcher && archiveClue?.date
    ? `Βάρδια · ${archiveClue.date.split('-').reverse().join('/')}` : '');
  writeText(document.querySelector('#archive-feedback'), !online ? 'Χάθηκε η σύνδεση με το φυλάκιο.'
    : state?.setting ? `Η θέση ${state.setting} καταγράφηκε στο κοινό σημειωματάριο.`
    : !archiveClue ? 'Φόρτωση αρχείου…'
    : state.players.length < 2 ? 'Περιμένεις τον δεύτερο παίκτη.'
    : archiveError === 429 ? retryMessage
    : archiveError === 422 ? 'Η καταχώριση δεν ταιριάζει. Περίμενε λίγο πριν ξαναδοκιμάσεις.'
    : identified ? 'Το δελτίο της βάρδιας είναι διαθέσιμο στον παίκτη της έρευνας.'
    : researcher ? '' : 'Περιμένεις την εγγραφή του φάρου.');
}

function renderArchiveData() {
  archiveCompass.replaceChildren();
  archiveClue.directions.forEach((direction, index) => {
    const term = document.createElement('dt');
    const value = document.createElement('dd');
    term.textContent = direction;
    value.textContent = archiveClue.positions[index];
    archiveCompass.append(term, value);
  });
  archiveHours.replaceChildren();
  const number = new Intl.NumberFormat('el-GR', { minimumFractionDigits: 1 });
  for (const reading of archiveClue.report) {
    const row = archiveHours.insertRow();
    for (const value of [
      `${String(reading.hour).padStart(2, '0')}:00`, number.format(reading.gust), reading.direction,
    ]) {
      row.insertCell().textContent = value;
    }
  }
}

function renderRadio() {
  const listener = state?.seat === 0;
  const canConfirm = listener && online && !busy && radioState?.ready && !radioState.message;
  radioForm.hidden = !listener;
  const book = document.querySelector('#radio-book');
  book.hidden = listener || !radioState?.key.length;
  const key = document.querySelector('#radio-key');
  if (book.hidden) {
    key.replaceChildren();
    book.open = false;
  } else if (!key.childElementCount) {
    radioState.key.forEach((code, digit) => {
      const term = document.createElement('dt');
      const value = document.createElement('dd');
      term.textContent = digit;
      value.textContent = code;
      key.append(term, value);
    });
  }
  partnerSignal.disabled = !canConfirm;
  submitSignal.disabled = !canConfirm;
  radioReconnect.hidden = online;
  document.querySelector('#radio-signal').hidden = !listener;
  writeText(document.querySelector('#radio-role'), listener ? 'Παλμοί λήψης' : 'Καταχώριση λήψης');
  writeText(document.querySelector('#radio-instructions'), listener
    ? 'Διάβασε τις ομάδες παλμών στον συμπαίκτη σου. Καταχώρισε τα ψηφία που θα σου πει, με τη σειρά.'
    : 'Άνοιξε το βιβλίο Μορς. Αντιστοίχισε κάθε ομάδα παλμών που σου διαβάζει ο συμπαίκτης σου σε ένα ψηφίο και πες του ποιο είναι.');
  writeText(document.querySelector('#radio-signal'), radioState?.signal ?? '—');
  writeText(document.querySelector('#radio-feedback'), !online ? 'Χάθηκε η σύνδεση με τον ασύρματο.'
    : !radioState ? 'Σύνδεση με τον ασύρματο…'
    : radioState.message ? `Το μήνυμα καταγράφηκε. ${radioState.message}.`
    : !radioState.ready ? 'Περιμένεις τον δεύτερο παίκτη.'
    : radioError === 429 ? retryMessage
    : radioError === 422 ? 'Ο κωδικός απορρίφθηκε. Περίμενε λίγο πριν ξαναδοκιμάσεις.'
    : '');
}

function showConnection(connected, message) {
  online = connected;
  writeText(connection, message);
  connection.classList.toggle('error', !online);
  reconnect.hidden = online;
  roomReconnect.hidden = online;
}

function showMissingRoom() {
  const lostRoom = !!state;
  state = null;
  archiveClue = null;
  archiveError = 0;
  lanternError = 0;
  lanternForm.reset();
  archiveAnswer.value = '';
  if (wikidataDialog.open) wikidataDialog.close();
  wikidataFrame.removeAttribute('src');
  radioState = null;
  radioError = 0;
  partnerSignal.value = '';
  checked = true;
  if (room.open) room.close();
  if (lantern.open) lantern.close();
  if (archive.open) archive.close();
  if (radio.open) radio.close();
  showConnection(true, lostRoom ? 'Η βάρδια έληξε. Μπορείς να ξεκινήσεις νέα βάρδια με την ομάδα σου.' : '');
  if (lostRoom) writeText(lobbyFeedback, 'Η προηγούμενη βάρδια έληξε.');
  render();
}

function showDisconnected() {
  showConnection(false, 'Χάθηκε η σύνδεση με τον φάρο. Δοκίμασε ξανά.');
  writeText(feedback, 'Χάθηκε η σύνδεση. Επανασύνδεσε τον φάρο πριν συνεχίσεις.');
  render();
}

function acceptState(next, action, status = 200) {
  const changed = !online || state?.revision !== next.revision;
  state = next;
  checked = true;
  showConnection(true, 'Η κοινή πρόοδος της ομάδας αποθηκεύεται αυτόματα.');
  if (changed || action) {
    writeText(feedback, state.solved ? `Η γεννήτρια ζωντάνεψε. Βρήκατε τη ρύθμιση των ${state.power} V.`
      : status === 409 ? 'Η πρόοδος άλλαξε. Έλεγξε τις ενδείξεις και δοκίμασε ξανά.'
      : status === 429 ? retryMessage
      : status === 422 ? 'Ο μηχανισμός απορρίφθηκε. Η τελευταία ασφαλής ρύθμιση διατηρείται.'
      : state.seat === 1 ? 'Ο συμπαίκτης σου χειρίζεται τον πίνακα. Ζήτησέ του τις ενδείξεις.'
      : state.steps > 0 ? 'Ο μηχανισμός αποκρίθηκε. Συνέχισε.'
      : 'Διάβασε το σημείωμα και δοκίμασε τους μηχανισμούς.');
  }
  render();
}

function postForm(path, form) {
  return fetch(path + missionQuery, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams(form),
    signal: AbortSignal.timeout(6000),
  });
}

async function loadLobbyStatus() {
  try {
    const response = await fetch('/api/room' + missionQuery, { signal: AbortSignal.timeout(6000) });
    if (response.ok) {
      lobbyState = await response.json();
      render();
    }
  } catch {
    // Ignore transient lobby polling errors.
  }
}

async function loadState() {
  try {
    const response = await fetch(enginePath + missionQuery, { signal: AbortSignal.timeout(6000) });
    if (response.status === 401) {
      showMissingRoom();
      await loadLobbyStatus();
      return;
    }
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    acceptState(await response.json());
    if (archive.open && !archiveClue?.identified) await loadArchive();
    if (radio.open) {
      await acceptRadio(await fetch(radioPath + missionQuery, { signal: AbortSignal.timeout(6000) }));
    }
  } catch {
    showDisconnected();
  }
}

async function loadArchive() {
  const response = await fetch(archivePath + missionQuery, { signal: AbortSignal.timeout(6000) });
  if (response.status === 401) {
    showMissingRoom();
    return;
  }
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  const next = await response.json();
  const changed = archiveClue?.identified !== next.identified;
  archiveClue = next;
  if (changed) renderArchiveData();
  renderArchive();
}

lanternForm.addEventListener('submit', async event => {
  event.preventDefault();
  if (lanternControls.disabled) return;
  const findings = new FormData(lanternForm);
  busy = true;
  render();
  try {
    await pendingRefresh;
    if (!online || !state?.lanternReady || state.lanternConfirmed) return;
    const response = await postForm('/api/lantern', findings);
    if (response.status === 401) {
      showMissingRoom();
      return;
    }
    if (!response.ok && ![409, 422, 429].includes(response.status)) throw new Error(`HTTP ${response.status}`);
    lanternError = response.status;
    acceptState(await response.json());
  } catch {
    showDisconnected();
  } finally {
    busy = false;
    render();
    if (lantern.open) {
      if (!online) lanternReconnect.focus();
      else if (state?.lanternConfirmed) closeLantern.focus();
      else document.querySelector('#final-location').focus();
    }
  }
});

archiveForm.addEventListener('submit', async event => {
  event.preventDefault();
  if (submitMarker.disabled) return;
  const selection = state.seat === 1
    ? { record: archiveAnswer.value } : { setting: archiveAnswer.value };
  busy = true;
  render();
  try {
    await pendingRefresh;
    if (!state || !online || state.setting) return;
    const response = await postForm(archivePath, selection);
    if (response.status === 401) {
      showMissingRoom();
      return;
    }
    if (!response.ok && ![409, 422, 429].includes(response.status)) throw new Error(`HTTP ${response.status}`);
    archiveError = response.status;
    acceptState(await response.json());
    if (response.ok) {
      archiveAnswer.value = '';
      await loadArchive();
    }
  } catch {
    showDisconnected();
  } finally {
    busy = false;
    render();
    if (archive.open) {
      if (!online) archiveReconnect.focus();
      else if (state?.setting) closeArchive.focus();
      else if (!archiveAnswer.hidden) archiveAnswer.focus();
    }
  }
});

async function acceptRadio(response) {
  if (response.status === 401) {
    showMissingRoom();
    return;
  }
  if (!response.ok && ![409, 422, 429].includes(response.status)) {
    throw new Error(`HTTP ${response.status}`);
  }
  radioState = await response.json();
  if (radioState.message) state.message = radioState.message;
  render();
}

radioForm.addEventListener('submit', async event => {
  event.preventDefault();
  if (submitSignal.disabled) return;
  const signal = partnerSignal.value;
  busy = true;
  render();
  try {
    await pendingRefresh;
    if (!state || !online) return;
    const response = await postForm(radioPath, { signal });
    radioError = response.status;
    await acceptRadio(response);
    if (radioState?.message) partnerSignal.value = '';
  } catch {
    showDisconnected();
  } finally {
    busy = false;
    render();
    if (radio.open) {
      if (!online) radioReconnect.focus();
      else if (!partnerSignal.disabled) partnerSignal.focus();
      else document.querySelector('#close-radio').focus();
    }
  }
});

function refresh() {
  if (!busy && !pendingRefresh) {
    pendingRefresh = loadState().finally(() => { pendingRefresh = null; });
  }
}

async function act(action, button) {
  if (busy || !online || !state) return;
  const { revision } = state;
  busy = true;
  render();
  try {
    await pendingRefresh;
    if (!state || !online) return;
    const response = await postForm(enginePath, { action, revision });
    if (response.status === 401) {
      showMissingRoom();
      return;
    }
    if (!response.ok && ![409, 422, 429].includes(response.status)) throw new Error(`HTTP ${response.status}`);
    acceptState(await response.json(), action, response.status);
  } catch {
    // The POST may have reached the server. Refresh before allowing another action.
    showDisconnected();
  } finally {
    busy = false;
    render();
    if (room.open) {
      if (!online) roomReconnect.focus();
      else if (state.solved) document.querySelector('#return-island').focus();
      else button.focus();
    }
  }
}

async function submitRoom(startMode) {
  if (busy) return;
  busy = true;
  writeText(lobbyFeedback, '');
  render();
  try {
    await pendingRefresh;
    const response = await postForm('/api/room', { start: startMode });
    if (response.ok) {
      acceptState(await response.json());
    } else if (response.status === 401) {
      window.location.assign('/login?next=play');
    } else {
      const messages = {
        403: 'Μόνο ο δημιουργός της ομάδας μπορεί να ξεκινήσει ή να συνεχίσει τη βάρδια.',
        409: 'Η βάρδια δεν είναι διαθέσιμη για αυτήν την επιλογή.',
        503: 'Ο φάρος δεν είναι διαθέσιμος αυτή τη στιγμή.',
      };
      writeText(lobbyFeedback, messages[response.status] ?? 'Δεν έγινε η σύνδεση. Δοκίμασε ξανά.');
      await loadLobbyStatus();
    }
  } catch {
    // The room may have been created before the connection dropped.
    await loadState();
    if (!state) writeText(lobbyFeedback, 'Δεν έγινε η σύνδεση. Δοκίμασε ξανά.');
  } finally {
    busy = false;
    render();
    if (state) openRoom.focus();
  }
}

roomForm.addEventListener('submit', async event => {
  event.preventDefault();
  const mode = lobbyState?.isHost && !lobbyState?.roomActive && lobbyState?.hasSavedProgress ? 'resume' : 'yes';
  await submitRoom(mode);
});

newShift.addEventListener('click', () => submitRoom('new'));

controls.forEach(button => button.addEventListener('click', () => act(button.dataset.action, button)));
reconnect.addEventListener('click', refresh);
roomReconnect.addEventListener('click', refresh);
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && state) refresh();
  else if (!document.hidden && !state) loadLobbyStatus();
});
setInterval(() => {
  if (!document.hidden && state) refresh();
  else if (!document.hidden && !state && checked) loadLobbyStatus();
}, 1500);
refresh();
