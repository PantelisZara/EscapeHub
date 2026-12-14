const carriages = document.querySelectorAll('.train-carriages a');
const trainHint = document.querySelector('#train-hint');
function selectCarriage(carriage) {
  trainHint.hidden = true;
  for (const option of carriages) {
    option.setAttribute('aria-pressed', String(option === carriage));
  }
  openTrainPanel(carriage, carriage.getAttribute('aria-label'));
}

for (const carriage of carriages) {
  carriage.addEventListener('click', event => {
    event.preventDefault();
    selectCarriage(carriage);
  });
  carriage.addEventListener('keydown', event => {
    if (event.key === ' ' || event.key === 'Enter') event.preventDefault();
    if (event.key === 'Enter' && !event.repeat) selectCarriage(carriage);
  });
  carriage.addEventListener('keyup', event => {
    if (event.key === ' ') selectCarriage(carriage);
  });
}

const trainVideo = document.querySelector('#train-video');
const trainMotion = document.querySelector('#train-motion');
const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');

async function playTrain() {
  if (!trainVideo.hasAttribute('src')) trainVideo.src = trainVideo.dataset.src;
  try {
    await trainVideo.play();
  } catch {
    // The poster remains visible if playback is blocked or the video is unavailable.
  }
}

function updateMotionLabel() {
  trainMotion.textContent = trainVideo.paused ? 'Αναπαραγωγή κίνησης' : 'Παύση κίνησης';
}

trainMotion.hidden = false;
updateMotionLabel();
trainMotion.addEventListener('click', () => {
  if (trainVideo.paused) playTrain();
  else trainVideo.pause();
});
trainVideo.addEventListener('play', updateMotionLabel);
trainVideo.addEventListener('pause', updateMotionLabel);
trainVideo.addEventListener('error', () => {
  trainVideo.hidden = true;
  trainMotion.hidden = true;
});
reducedMotion.addEventListener('change', event => { if (event.matches) trainVideo.pause(); });
if (!reducedMotion.matches) playTrain();

const trainPanel = document.querySelector('#train-panel');
const panelSections = trainPanel.querySelectorAll(':scope > section');
const panelTitle = document.querySelector('#train-panel-title');
const feedback = document.querySelector('#interrogation-feedback');
const suspects = document.querySelector('#train-suspects');
const suspectCarriage = document.querySelector('.train-carriages [aria-controls="train-suspects"]');
const journal = document.querySelector('#train-journal');
const journalButton = document.querySelector('#open-journal');
const closeJournalButton = document.querySelector('#close-journal');
const journalStatus = document.querySelector('#journal-sync-status');
const journalUnread = document.querySelector('#journal-unread');
const npcList = document.querySelector('#interrogation-npcs');
const scene = document.querySelector('#interrogation-scene');
const speaker = document.querySelector('#interrogation-speaker');
const prompt = document.querySelector('#interrogation-prompt');
const questionsPanel = document.querySelector('#interrogation-questions');
const evidenceForm = document.querySelector('#interrogation-evidence-form');
const evidenceSelect = document.querySelector('#interrogation-evidence');
const evidenceSpeaker = document.querySelector('#evidence-speaker');
const dialogue = document.querySelector('#interrogation-dialogue');
const line = document.querySelector('#interrogation-line');
const announcement = document.querySelector('#interrogation-announcement');
const status = document.querySelector('#interrogation-status');
const refresh = document.querySelector('#refresh-interrogation');
const retry = document.querySelector('#retry-interrogation');
const investigationUrl = '/api/alps/interrogation' + (location.search === '?solo' ? '?solo' : '');

let investigation = { questions: [], findings: [] };
let activeNpc = '';
let activeQuestion = '';
let evidenceQuestion;
let typingTimer;
let responseText = '';
let loading = false;
let panelTrigger;
let lastCarriageFocus;
let journalScroll = 0;
const narrowJournal = window.matchMedia('(max-width: 48rem)');
const unreadFindings = new Set();

function emblem(npcId) {
  const namespace = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(namespace, 'svg');
  const use = document.createElementNS(namespace, 'use');
  svg.classList.add('alps-emblem');
  svg.setAttribute('aria-hidden', 'true');
  use.setAttribute('href', '#alps-' + npcId);
  svg.append(use);
  return svg;
}

function updateJournalBadge(discovered = []) {
  const last = discovered.at(-1);
  if (last) {
    journalUnread.dataset.npc = last.npcId;
    if (!reducedMotion.matches) {
      journalUnread.getAnimations().forEach(animation => animation.cancel());
      journalUnread.animate([{ scale: 0.6 }, { scale: 1.6, offset: 0.55 }, { scale: 1 }], 360);
    }
  }
  journalUnread.hidden = unreadFindings.size === 0 || !journal.hidden;
  journalButton.setAttribute('aria-description', unreadFindings.size ? 'Νέα ευρήματα' : '');
}

function openTrainPanel(trigger, title) {
  if (trainPanel.open && panelTrigger === trigger) return;
  const section = document.getElementById(trigger.getAttribute('aria-controls'));
  panelTrigger = trigger;
  panelTitle.textContent = title;
  for (const panelSection of panelSections) panelSection.hidden = panelSection !== section;
  feedback.hidden = section !== suspects;
  finishDialogue();
  if (!trainPanel.open) trainPanel.show();
  trainPanel.scrollTop = 0;
  trainPanel.querySelector('header button').focus({ preventScroll: true });
  if (!feedback.hidden || section.classList.contains("physical-panel")) loadInterrogation();
}

function finishDialogue() {
  clearInterval(typingTimer);
  line.textContent = responseText;
  dialogue.classList.remove('typing');
}

function showDialogue(finding, animate = false) {
  finishDialogue();
  const statement = finding?.statement ?? '';
  announcement.textContent = statement;
  responseText = statement;
  dialogue.hidden = !finding;
  prompt.hidden = Boolean(finding);
  if (!animate || reducedMotion.matches || !finding) {
    line.textContent = statement;
    return;
  }
  const characters = Array.from(statement);
  let elapsed = 0;
  const cueTimes = characters.map(character => {
    elapsed += /[.!;…]/.test(character) ? 145 : /[,·]/.test(character) ? 75 : 28;
    return elapsed;
  });
  const started = performance.now();
  let length = 0;
  line.textContent = '';
  dialogue.classList.add('typing');
  typingTimer = setInterval(() => {
    const time = performance.now() - started;
    while (length < cueTimes.length && cueTimes[length] <= time) length++;
    if (length >= characters.length) finishDialogue();
    else line.textContent = characters.slice(0, length).join('');
  }, 30);
}

function showEvidenceForm(question) {
  evidenceQuestion = question;
  evidenceSelect.replaceChildren(new Option('Επίλεξε τεκμήριο', ''),
    ...investigation.findings.map(finding => new Option(finding.npc + ' — ' + finding.statement, finding.id)));
  updateEvidenceSpeaker();
  evidenceForm.hidden = false;
  evidenceSelect.focus();
}

function updateEvidenceSpeaker() {
  const selected = investigation.findings.find(finding => finding.id === evidenceSelect.value);
  evidenceSpeaker.hidden = !selected;
  if (!selected) return;
  evidenceSpeaker.dataset.npc = selected.npcId;
  evidenceSpeaker.replaceChildren(selected.npc);
  if (selected.npcId) evidenceSpeaker.prepend(emblem(selected.npcId));
}

function renderJournal() {
  const scroll = journal.scrollTop;
  const { findings } = investigation;
  document.querySelector('#journal-empty').hidden = findings.length > 0;
  document.querySelector('#journal-count').textContent = findings.length === 1
    ? '1 καταγραφή' : findings.length + ' καταγραφές';
  const groups = new Map();
  for (const finding of findings) {
    const group = finding.npcId || finding.id;
    if (!groups.has(group)) groups.set(group, []);
    groups.get(group).push(finding);
  }
  document.querySelector('#interrogation-findings').replaceChildren(...Array.from(groups, ([npcId, entries]) => {
    const item = document.createElement('li');
    item.dataset.npc = entries[0].npcId;
    const label = document.createElement('h3');
    if (entries[0].npcId) label.append(emblem(npcId));
    label.append(entries[0].npc);
    item.append(label);
    for (const finding of entries) {
      const statement = document.createElement('p');
      statement.textContent = finding.statement;
      if (finding.contradiction || unreadFindings.has(finding.id)) {
        const tag = document.createElement('small');
        tag.textContent = finding.contradiction ? 'Αντίφαση' : 'Νέο εύρημα';
        if (finding.contradiction) tag.classList.add('contradiction');
        statement.prepend(tag);
      }
      item.append(statement);
    }
    return item;
  }));
  journal.scrollTop = scroll;
}

function questionCard(question, findings) {
  const finding = findings.find(item => item.id === question.findingId);
  const card = document.createElement('button');
  card.type = 'button';
  card.className = 'interrogation-question';
  card.dataset.question = question.id;
  card.textContent = question.prompt;
  if (finding || question.asked || question.requiresEvidence) {
    const label = document.createElement('small');
    label.textContent = finding ? 'Καταγράφηκε' : question.asked ? 'Ρωτήθηκε' : 'Παρουσίαση τεκμηρίου';
    card.append(label);
  }
  if (finding || question.asked) card.classList.add('asked');
  card.disabled = !finding && (question.complete || question.blocked);
  card.setAttribute('aria-pressed', String(activeQuestion === question.id));
  card.addEventListener('click', () => {
    if (finding) {
      activeQuestion = question.id;
      evidenceForm.hidden = true;
      showDialogue(finding);
      renderScene();
      questionsPanel.querySelector('[aria-pressed="true"]')?.focus();
    } else if (question.requiresEvidence) {
      showEvidenceForm(question);
    } else {
      loadInterrogation(new URLSearchParams({ question: question.id, revision: question.revision }));
    }
  });
  return card;
}

function renderScene() {
  const { questions, findings } = investigation;
  const available = questions.filter(question => question.npcId === activeNpc);
  if (scene.dataset.npc !== activeNpc) {
    scene.dataset.npc = activeNpc;
    document.querySelector('#interrogation-emblem').replaceChildren(...(activeNpc ? [emblem(activeNpc)] : []));
  }
  speaker.textContent = available[0]?.npc ?? '';
  document.querySelector('#interrogation-role').hidden = activeNpc !== 'simon';
  const focusedQuestion = questionsPanel.contains(document.activeElement)
    ? document.activeElement.dataset.question : '';
  questionsPanel.replaceChildren(...available.map(question => questionCard(question, findings)));
  if (focusedQuestion) {
    Array.from(questionsPanel.children).find(button => button.dataset.question === focusedQuestion)
      ?.focus({ preventScroll: true });
  }
  const blocked = available.find(question => question.blocked);
  if (blocked) {
    const reconsider = document.createElement('button');
    reconsider.type = 'button';
    reconsider.className = 'secondary-button';
    reconsider.textContent = 'Ξανασκέψου την ερώτηση';
    reconsider.addEventListener('click', () => loadInterrogation(new URLSearchParams({
      question: blocked.id, revision: blocked.revision, action: 'reconsider'
    })));
    questionsPanel.append(reconsider);
  }
}

function renderNpcs() {
  const roster = new Map(investigation.questions.map(question => [question.npcId, question.npc]));
  if (!roster.has(activeNpc)) activeNpc = roster.keys().next().value ?? '';
  document.querySelector('#interrogation-layout').hidden = !activeNpc;
  const restoreFocus = npcList.contains(document.activeElement);
  npcList.replaceChildren(...Array.from(roster, ([npcId, name]) => {
    const button = document.createElement('button');
    button.type = 'button';
    button.dataset.npc = npcId;
    const label = document.createElement('span');
    label.className = 'npc-name';
    label.textContent = name;
    button.append(emblem(npcId), label);
    const asked = investigation.findings.filter(finding => finding.npcId === npcId);
    const followUp = investigation.questions.some(question => question.npcId === npcId
      && question.requiresEvidence && !asked.some(finding => finding.id === question.id));
    const isNew = asked.some(finding => unreadFindings.has(finding.id));
    const marks = [followUp && ['↗', 'Διαθέσιμη συνέχεια'], isNew && ['•', 'Νέο εύρημα'],
      asked.length > 0 && ['✓', 'Κατάθεση καταγράφηκε']].filter(Boolean);
    const markers = document.createElement('span');
    markers.className = 'npc-marks';
    markers.setAttribute('aria-hidden', 'true');
    markers.textContent = marks.map(([symbol]) => symbol).join(' ');
    button.append(markers);
    button.setAttribute('aria-description', marks.map(([, description]) => description).join('. '));
    button.setAttribute('aria-pressed', String(npcId === activeNpc));
    button.addEventListener('click', () => {
      if (npcId === activeNpc) return;
      activeNpc = npcId;
      for (const npc of npcList.children) npc.setAttribute('aria-pressed', String(npc === button));
      const finding = investigation.findings.findLast(item => item.npcId === npcId);
      activeQuestion = investigation.questions.find(question => question.findingId === finding?.id)?.id ?? '';
      evidenceForm.hidden = true;
      showDialogue(finding);
      renderScene();
      if (!reducedMotion.matches) {
        scene.getAnimations().forEach(animation => animation.cancel());
        scene.animate([{ opacity: 0.5, transform: 'translateX(6px)' }, { opacity: 1 }], 180);
      }
    });
    return button;
  }));
  if (restoreFocus) npcList.querySelector('[aria-pressed="true"]')?.focus();
}

let pollingInvestigation = false;
let pendingAction;

async function loadInterrogation(body, quiet = false) {
  if (loading) {
    if (pollingInvestigation && body && !pendingAction) {
      pendingAction = body;
    }
    return;
  }
  loading = true;
  pollingInvestigation = !body;
  refresh.disabled = true;
  if (!quiet) trainPanel.setAttribute('aria-busy', 'true');
  const questionId = body?.get('question');
  const puzzle = body?.get('puzzle');
  const physicalStatus = puzzle === 'timeline' ? timelineFeedback : document.querySelector(puzzle === 'luggage' || (!puzzle && !luggagePanel.hidden)
    ? '#luggage-feedback' : '#identity-feedback');
  const requestedNpc = activeNpc;
  if (!quiet) {
    retry.hidden = true;
    status.classList.remove('finding-notice', 'contradiction');
    status.textContent = 'Φόρτωση καταθέσεων…';
  }
  try {
    const response = await fetch(investigationUrl, {
      signal: AbortSignal.timeout(7000),
      ...(body && { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body })
    });
    if (response.status === 400 && !puzzle) {
      status.textContent = 'Η ερώτηση ή το τεκμήριο δεν είναι διαθέσιμα.';
      return;
    }
    if (response.status === 401 || (response.status === 403 && !puzzle)) {
      const message = response.status === 401
        ? 'Η σύνδεσή σου έληξε. Συνδέσου ξανά από τις Αποστολές.'
        : 'Η έρευνα δεν είναι ενεργή. Επίστρεψε στην επιλογή ρόλων.';
      journalStatus.textContent = message;
      status.textContent = message;
      if (!identityPanel.hidden || !luggagePanel.hidden) physicalStatus.textContent = message;
      retry.hidden = false;
      return;
    }
    const puzzleError = puzzle && [400, 403, 422].includes(response.status);
    if (!response.ok && response.status !== 409 && !puzzleError) throw new Error('Interrogation HTTP ' + response.status);
    const previous = investigation;
    investigation = await response.json();
    document.querySelector('#alps-terminal').hidden = !investigation.canResearch;
    document.querySelector('#terminal-role').hidden = investigation.canResearch;
    if (JSON.stringify(previous.physical) !== JSON.stringify(investigation.physical)) {
      renderPhysical(investigation.physical);
    }
    updateTimelineControls();
    journalStatus.textContent = '';
    if (puzzle) {
      physicalStatus.textContent = puzzle === 'timeline'
        ? response.status === 422 ? 'Η σειρά δεν συμφωνεί με τις καταγραφές. Δοκίμασε ξανά.'
          : response.status === 403 ? 'Ο Αρχειοθέτης ελέγχει τη σειρά.'
          : response.status === 400 ? 'Οι κάρτες δεν αναγνωρίστηκαν.'
          : 'Το χρονολόγιο καταγράφηκε στο ημερολόγιο.'
        : puzzle === 'luggage' ? investigation.luggageFeedback
        : response.status === 422 ? 'Τα πεδία δεν τεκμηριώνουν το ταίριασμα.'
        : response.status === 409 ? 'Η έρευνα έχει ήδη ενημερωθεί.'
        : response.status === 400 ? 'Η επιλογή δεν αναγνωρίστηκε.'
        : 'Η ταυτότητα επαληθεύτηκε. Δες το ημερολόγιο.';
    }
    const discovered = investigation.findings.filter(finding => !previous.findings.some(item => item.id === finding.id));
    if (previous.canAsk !== undefined) {
      for (const finding of discovered) unreadFindings.add(finding.id);
      updateJournalBadge(discovered);
    }
    if (!journal.hidden && discovered.length) renderJournal();
    if (!evidenceForm.hidden) {
      for (const finding of discovered) {
        evidenceSelect.add(new Option(finding.npc + ' — ' + finding.statement, finding.id));
      }
    }
    const questionsChanged = JSON.stringify(previous.questions) !== JSON.stringify(investigation.questions);
    if (questionsChanged || discovered.some(finding => finding.npcId)) {
      const followUp = investigation.questions.some(question => question.requiresEvidence
        && !investigation.findings.some(finding => finding.id === question.id));
      suspectCarriage.toggleAttribute('data-follow-up', followUp);
      suspectCarriage.setAttribute('aria-description', followUp ? 'Διαθέσιμη συνέχεια στην ανάκριση' : '');
      renderNpcs();
    }
    if (!quiet) status.textContent = '';
    if (response.status === 409 && !puzzle) {
      evidenceForm.hidden = true;
      status.textContent = 'Ο γύρος έχει ήδη αλλάξει.';
    }
    document.querySelector('#interrogation-role-note').hidden = investigation.canAsk;
    if (investigation.reply) {
      const answered = investigation.questions.find(question => question.id === questionId);
      const finding = investigation.findings.find(item => item.id === answered?.findingId);
      const isNew = finding && !previous.findings.some(item => item.id === finding.id);
      if (activeNpc === requestedNpc) {
        activeQuestion = questionId;
        document.querySelector('#interrogation-brief').open = false;
        evidenceForm.hidden = true;
        showDialogue(investigation.reply, trainPanel.open && !suspects.hidden);
      }
      if (isNew) {
        const contradiction = finding.contradiction;
        status.dataset.npc = finding.npcId;
        status.textContent = contradiction ? 'Αποκαλύφθηκε αντίφαση' : 'Νέο εύρημα στο ημερολόγιο';
        status.classList.add('finding-notice');
        if (contradiction) status.classList.add('contradiction');
      }
    }
    if (questionsChanged || investigation.reply) renderScene();
    if (investigation.reply && activeNpc === requestedNpc && trainPanel.open && !suspects.hidden) dialogue.focus({ preventScroll: true });
  } catch (error) {
    if (puzzle || !identityPanel.hidden || !luggagePanel.hidden) physicalStatus.textContent = 'Η επικοινωνία διακόπηκε.';
    console.warn('Alps interrogation request failed:', error);
    journalStatus.textContent = 'Η ενημέρωση διακόπηκε. Δοκίμασε ανανέωση.';
    if (!quiet) {
      status.textContent = 'Η επικοινωνία διακόπηκε. Ανανέωσε τις καταθέσεις.';
      retry.hidden = false;
    }
  } finally {
    refresh.disabled = false;
    trainPanel.removeAttribute('aria-busy');
    loading = false;
    pollingInvestigation = false;
    if (pendingAction) {
      const queued = pendingAction;
      pendingAction = undefined;
      void loadInterrogation(queued);
    }
  }
}

function markJournalRead() {
  unreadFindings.clear();
  updateJournalBadge();
  renderNpcs();
}

function closeJournal() {
  journalScroll = journal.scrollTop;
  journal.hidden = true;
  journalButton.setAttribute('aria-expanded', 'false');
  markJournalRead();
  if (narrowJournal.matches && trainPanel.open && lastCarriageFocus?.isConnected) {
    lastCarriageFocus.focus({ preventScroll: true });
  }
  else journalButton.focus({ preventScroll: true });
}

journalButton.addEventListener('click', () => {
  if (!journal.hidden) {
    closeJournal();
    return;
  }
  journal.hidden = false;
  journalButton.setAttribute('aria-expanded', 'true');
  updateJournalBadge();
  renderJournal();
  journal.scrollTop = journalScroll;
  closeJournalButton.focus({ preventScroll: true });
  void loadInterrogation(undefined, true);
});
closeJournalButton.addEventListener('click', closeJournal);
journal.addEventListener('keydown', event => {
  if (event.key === 'Escape') closeJournal();
});
trainPanel.addEventListener('focusin', event => { lastCarriageFocus = event.target; });
trainPanel.addEventListener('close', () => {
  if (trainPanel.open) return;
  finishDialogue();
  panelTrigger?.focus({ preventScroll: true });
});
trainPanel.addEventListener('keydown', event => {
  if (event.key === 'Escape') trainPanel.close();
});
retry.addEventListener('click', () => loadInterrogation());
dialogue.addEventListener('click', finishDialogue);
reducedMotion.addEventListener('change', event => { if (event.matches) finishDialogue(); });
refresh.addEventListener('click', () => loadInterrogation(undefined, true));
evidenceSelect.addEventListener('change', updateEvidenceSpeaker);
evidenceForm.addEventListener('submit', event => {
  event.preventDefault();
  loadInterrogation(new URLSearchParams({
    question: evidenceQuestion.id, revision: evidenceQuestion.revision, evidence: evidenceSelect.value
  }));
});

const identityPanel = document.querySelector('#train-belongings');
const luggagePanel = document.querySelector('#train-luggage');
const documents = document.querySelector('#alps-documents');
const compare = document.querySelector('#compare-documents');
const fieldLabels = { birth: 'Ημερομηνία γέννησης', mark: 'Σημάδι στο χαρτί', seal: 'Σφραγίδα' };
const luggageControls = document.querySelectorAll('#luggage-case button');

function selectedFields(card) {
  return Array.from(card?.querySelectorAll('[aria-pressed="true"]') ?? [], button => button.dataset.field).join(',');
}

const documentMarks = {
  'Λοξή διπλή γραμμή': 'M12 28Q24 21 42 13 M17 35Q25 30 39 22',
  'Κύκλος με τελεία': 'M15 24Q15 12 28 12Q42 12 42 24Q42 36 28 36Q15 36 15 24 M28 24h1'
};

function documentImprint(field, value) {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('viewBox', '0 0 80 46');
  svg.setAttribute('aria-hidden', 'true');
  svg.classList.add('document-imprint', field);
  if (field === 'mark') {
    const path = document.createElementNS(ns, 'path');
    path.setAttribute('d', documentMarks[value] ?? '');
    svg.append(path);
  } else {
    const frame = document.createElementNS(ns, 'rect');
    frame.setAttribute('x', '5');
    frame.setAttribute('y', '7');
    frame.setAttribute('width', '70');
    frame.setAttribute('height', '32');
    frame.setAttribute('rx', '3');
    const serial = document.createElementNS(ns, 'text');
    serial.setAttribute('x', '40');
    serial.setAttribute('y', '28');
    serial.textContent = value;
    svg.append(frame, serial);
  }
  return svg;
}

function renderDocuments(records) {
  documents.replaceChildren(...records.map(record => {
    const card = document.createElement('article');
    card.className = 'alps-document';
    card.dataset.record = record.id;
    const provenance = document.createElement('span');
    provenance.className = 'document-provenance';
    provenance.textContent = record.id === 'passenger' ? 'Γραφείο επιβίβασης' : 'Αρχείο ανανεώσεων · Αντίγραφο';
    const title = document.createElement('h4');
    title.textContent = record.title;
    const fields = document.createElement('div');
    fields.className = 'alps-document-fields';
    for (const [field, label] of Object.entries(fieldLabels)) {
      const button = document.createElement('button');
      button.type = 'button';
      button.dataset.field = field;
      button.setAttribute('aria-pressed', 'false');
      const caption = document.createElement('small');
      caption.textContent = label;
      button.append(caption);
      if (field === 'birth') {
        button.append(record[field]);
      } else {
        button.append(documentImprint(field, record[field]));
        button.setAttribute('aria-label', label + ' ' + record[field]);
      }
      fields.append(button);
    }
    card.append(provenance, title, fields);
    return card;
  }));
}

function updateCompare() {
  const passenger = selectedFields(documents.firstElementChild);
  const archive = selectedFields(documents.querySelector('[data-selected]'));
  compare.disabled = investigation.physical.identitySolved || !passenger || !archive;
}

documents.addEventListener('click', event => {
  const button = event.target.closest('button');
  if (!button) return;
  const card = button.closest('[data-record]');
  if (card.dataset.record !== 'passenger' && !card.hasAttribute('data-selected')) {
    const previous = documents.querySelector('[data-selected]');
    previous?.removeAttribute('data-selected');
    previous?.querySelectorAll('[aria-pressed=true]').forEach(field => field.setAttribute('aria-pressed', 'false'));
    card.setAttribute('data-selected', '');
  }
  button.setAttribute('aria-pressed', String(button.getAttribute('aria-pressed') !== 'true'));
  updateCompare();
});

compare.addEventListener('click', () => {
  const archive = documents.querySelector('[data-selected]');
  loadInterrogation(new URLSearchParams({
    puzzle: 'identity', record: archive.dataset.record,
    passenger: selectedFields(documents.firstElementChild), archive: selectedFields(archive)
  }));
});

function renderPhysical(state) {
  if (!documents.firstElementChild) renderDocuments(state.documents);
  updateCompare();
  document.querySelector('#luggage-preparation').textContent = state.preparation
    ? 'Ετικέτα βάσης · ' + state.preparation : '';
  document.querySelector('#luggage-inspection').textContent = state.inspection
    ? 'Ετικέτα δίσκου · ' + state.inspection : '';
  const position = {
    TRANSIT: 'Βάση διπλωμένη · Μεταφορά · Δίσκος μέσα',
    SUPPORTED: 'Βάση ανοιχτή · Μεταφορά · Δίσκος μέσα',
    INSPECTION: 'Βάση ανοιχτή · Επιθεώρηση · Δίσκος μέσα',
    EXTENDED: 'Βάση ανοιχτή · Επιθεώρηση · Δίσκος έξω',
    OPEN: 'Η θήκη άνοιξε. Τα έγγραφα καταγράφηκαν στο ημερολόγιο.'
  }[state.luggageState];
  const progress = document.querySelector('#luggage-progress');
  if (progress.textContent !== position) progress.textContent = position;
  const luggageCase = document.querySelector('#luggage-case');
  luggageCase.dataset.state = state.luggageState;
  for (const button of luggageControls) {
    button.disabled = state.luggageSolved || !state[button.dataset.side];
  }
  if (state.identitySolved) {
    document.querySelector('#identity-feedback').textContent = 'Η ταυτότητα επαληθεύτηκε. Δες το ημερολόγιο.';
  }
}

for (const button of luggageControls) {
  button.disabled = true;
  button.addEventListener('click', () => loadInterrogation(new URLSearchParams({
    puzzle: 'luggage', action: button.dataset.action, revision: investigation.physical.revision
  })));
}

setInterval(() => {
  const livePanel = trainPanel.open && (!luggagePanel.hidden || !suspects.hidden || !recordsPanel.hidden);
  if (!document.hidden && (!journal.hidden || livePanel)) loadInterrogation(undefined, true);
}, 3000);

const terminalStatus = document.querySelector('#terminal-feedback');
const terminalWeather = document.querySelector('#terminal-weather');
const terminalReadings = document.querySelector('#terminal-readings');
const terminalStation = document.querySelector('#terminal-station');
let terminalBusy = false;

for (const action of ['search', 'weather', 'transfer', 'archive']) {
  const form = document.querySelector('#terminal-' + action);
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (terminalBusy) return;
    terminalBusy = true;
    const submit = form.querySelector('button');
    submit.disabled = true;
    terminalStatus.textContent = 'Αναζήτηση…';
    const body = new URLSearchParams(new FormData(form));
    body.set('action', action);
    try {
      const response = await fetch(investigationUrl.replace('/interrogation', '/terminal'), {
        method: 'POST', signal: AbortSignal.timeout(8000),
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body
      });
      if (!response.ok) {
        terminalStatus.textContent = ({
          403: 'Το τερματικό είναι διαθέσιμο στον Αναλυτή.',
          409: 'Η έρευνα άλλαξε ή το εύρημα έχει ήδη καταγραφεί.',
          422: 'Τα στοιχεία δεν ταιριάζουν. Έλεγξε τον σταθμό, την ώρα και τον τύπο παραλαβής.',
          503: 'Η υπηρεσία δεν είναι διαθέσιμη για αυτή την αναζήτηση. Δοκίμασε ξανά.'
        })[response.status] || 'Η αναζήτηση δεν ολοκληρώθηκε.';
        return;
      }
      const result = await response.json();
      const source = result.source === 'live' ? 'από την υπηρεσία' : 'από αποθηκευμένα δεδομένα';
      terminalStatus.textContent = '';
      if (action === 'search') {
        terminalStation.replaceChildren(new Option('Επίλεξε σταθμό', ''),
          ...result.values.map(station => new Option(station.name, station.id)));
        terminalWeather.hidden = result.values.length === 0;
        terminalReadings.hidden = true;
        document.querySelector('#terminal-station-source').textContent = 'Swiss Transport · ' + source;
        if (terminalWeather.hidden) terminalStatus.textContent = 'Δεν βρέθηκε σταθμός.';
      } else if (action === 'weather') {
        if (terminalStation.value !== body.get('station')) return;
        const rows = [18, 19, 20].map(hour => {
          const row = document.createElement('tr');
          const label = document.createElement('label');
          const radio = document.createElement('input');
          radio.type = 'radio';
          radio.name = 'hour';
          radio.setAttribute('aria-label', 'Ώρα ' + hour + ':00');
          radio.value = String(hour);
          radio.required = true;
          radio.setAttribute('form', 'terminal-transfer');
          label.append(radio, hour + ':00');
          row.insertCell().append(label);
          row.insertCell().textContent = result.values[hour].toLocaleString('el-GR');
          return row;
        });
        document.querySelector('#terminal-hours').replaceChildren(...rows);
        document.querySelector('#terminal-weather-source').textContent = 'Open-Meteo · Εκτίμηση για την περιοχή, ' + source + '.';
        terminalReadings.hidden = false;
      } else {
        terminalStatus.textContent = 'Τα στοιχεία μπήκαν στο ημερολόγιο.';
        void loadInterrogation(undefined, true);
      }
    } catch (error) {
      terminalStatus.textContent = 'Η επικοινωνία διακόπηκε. Δοκίμασε ξανά.';
      console.warn('Alps terminal request failed:', error);
    } finally {
      submit.disabled = false;
      terminalBusy = false;
    }
  });
}
terminalStation.addEventListener('change', () => { terminalReadings.hidden = true; });

const recordsPanel = document.querySelector('#train-records');
const timelineForm = document.querySelector('#timeline-form');
const timelineCards = document.querySelector('#timeline-cards');
const timelineFeedback = document.querySelector('#timeline-feedback');
const timelineMove = document.querySelector('#timeline-move');
const timelineSubmit = timelineForm.querySelector('button[type="submit"]');

function updateTimelineControls() {
  const { canArrange, timelineSolved } = investigation;
  const editable = canArrange && !timelineSolved;
  document.querySelector('#timeline-role').hidden = canArrange;
  timelineForm.hidden = timelineSolved;
  timelineSubmit.disabled = !editable;
  for (const card of timelineCards.children) {
    card.classList.toggle('timeline-movable', Boolean(editable));
    for (const button of card.querySelectorAll('button')) button.disabled = !editable;
  }
  if (timelineSolved) timelineFeedback.textContent = 'Το χρονολόγιο καταγράφηκε στο ημερολόγιο.';
}

function moveTimelineCard(card, target, after) {
  target.insertAdjacentElement(after ? 'afterend' : 'beforebegin', card);
  const position = Array.from(timelineCards.children).indexOf(card) + 1;
  timelineMove.textContent = card.querySelector('strong').textContent + ' · θέση ' + position + ' από 4';
}

for (const card of timelineCards.children) {
  const controls = document.createElement('span');
  controls.className = 'timeline-controls';
  for (const [arrow, label, after] of [['↑', 'Πάνω', false], ['↓', 'Κάτω', true]]) {
    const button = document.createElement('button');
    button.type = 'button';
    button.disabled = true;
    button.className = 'secondary-button';
    button.textContent = arrow;
    button.setAttribute('aria-label', label + ' · ' + card.querySelector('strong').textContent);
    button.addEventListener('click', () => {
      const target = after ? card.nextElementSibling : card.previousElementSibling;
      if (target) {
        moveTimelineCard(card, target, after);
        button.focus();
      }
    });
    controls.append(button);
  }
  card.append(controls);
  card.addEventListener('pointerdown', event => {
    if (event.pointerType !== 'mouse' || event.button !== 0 || event.target.closest('button')
        || !card.classList.contains('timeline-movable')) return;
    event.preventDefault();
    card.setPointerCapture(event.pointerId);
  });
  card.addEventListener('pointerup', event => {
    if (!card.hasPointerCapture(event.pointerId) || !card.classList.contains('timeline-movable')) return;
    const target = document.elementFromPoint(event.clientX, event.clientY)?.closest('[data-card]');
    if (!target || target === card || target.parentElement !== timelineCards) return;
    const bounds = target.getBoundingClientRect();
    moveTimelineCard(card, target, event.clientY > bounds.top + bounds.height / 2);
  });
}

timelineForm.addEventListener('submit', event => {
  event.preventDefault();
  const order = Array.from(timelineCards.children, card => card.dataset.card).join(',');
  loadInterrogation(new URLSearchParams({ puzzle: 'timeline', order }));
});

loadInterrogation();
