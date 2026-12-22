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

let motionRequested = !reducedMotion.matches;
function updateTrainPlayback() {
  if (motionRequested && !document.hidden) void playTrain();
  else trainVideo.pause();
}

trainMotion.hidden = false;
updateMotionLabel();
trainMotion.addEventListener('click', () => {
  motionRequested = trainVideo.paused;
  updateTrainPlayback();
});
trainVideo.addEventListener('play', updateMotionLabel);
trainVideo.addEventListener('pause', updateMotionLabel);
trainVideo.addEventListener('error', () => {
  trainVideo.hidden = true;
  trainMotion.hidden = true;
});
reducedMotion.addEventListener('change', event => {
  if (event.matches) motionRequested = false;
  updateTrainPlayback();
});
updateTrainPlayback();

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
const investigationUrl = '/api/alps/interrogation' + location.search;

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
  window.scrollTo(0, 0);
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
    ...investigation.findings.map(finding => new Option(findingTitle(finding), finding.id)));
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

const journalGroups = [
  ['◈', 'Ταυτοποίηση', ['passenger-identity', 'search-warrant', 'luggage-transfer-slip']],
  ['▤', 'Η βαλίτσα', ['k17-technical-report', 'k17-next-of-kin']],
  ['◷', 'Το άλλοθι', ['spiez-transfer-receipt', 'vincent-spiez']]
];
const journalTitles = {
  clara: 'Κατάθεση Clara',
  'k17-technical-report': 'Τεκμήριο Κ-17',
  'k17-next-of-kin': 'Παλιά κατάθεση Vincent',
  'simon-access': 'Πρόσβαση στις αποσκευές',
  vincent: 'Αρχικό άλλοθι Vincent',
  'vincent-spiez': 'Ψεύτικο άλλοθι Vincent'
};

function suspectName(id, fallback) {
  return investigation.people?.find(person => person.npcId === id)?.name.split(' ')[0] ?? fallback;
}

function findingTitle(finding) {
  const title = journalTitles[finding.id];
  return title?.replace(/Clara|Vincent/g, name => suspectName(name.toLowerCase(), name))
    ?? (finding.npcId ? 'Κατάθεση ' + finding.npc.split(' ')[0] : finding.npc);
}

function vincentNeedsEvidence() {
  const hasFinding = id => investigation.findings.some(finding => finding.id === id);
  return hasFinding('spiez-transfer-receipt') && !hasFinding('vincent-spiez');
}

function vincentPrompt() {
  const mark = document.createElement('span');
  mark.className = 'vincent-prompt';
  mark.textContent = '?';
  mark.title = 'Δείξε την απόδειξη στον ' + suspectName('vincent', 'Vincent');
  mark.setAttribute('aria-label', mark.title);
  return mark;
}

function renderJournal() {
  const scroll = journal.scrollTop;
  const { findings } = investigation;
  document.querySelector('#journal-people-list').replaceChildren(...(investigation.people ?? []).map(person => {
    const row = document.createElement('li');
    row.dataset.npc = person.npcId;
    row.append(emblem(person.npcId), person.name);
    if (!boardPanel.hidden) {
      enableJournalDrag(row, person.id);
      row.append(journalPin(person));
    }
    return row;
  }));
  document.querySelector('#journal-empty').hidden = findings.length > 0;
  document.querySelector('#journal-count').textContent = findings.length === 1
    ? '1 καταγραφή' : findings.length + ' καταγραφές';
  const groupedIds = journalGroups.flatMap(([, , ids]) => ids);
  const groups = [['◉', 'Καταθέσεις υπόπτων', findings.filter(finding => !groupedIds.includes(finding.id))],
    ...journalGroups.map(([icon, title, ids]) => [icon, title,
      ids.map(id => findings.find(finding => finding.id === id)).filter(Boolean)])];
  document.querySelector('#interrogation-findings').replaceChildren(...groups.filter(([, , entries]) => entries.length)
    .map(([icon, title, entries]) => {
    const item = document.createElement('li');
    const label = document.createElement('h3');
    const symbol = document.createElement('span');
    symbol.setAttribute('aria-hidden', 'true');
    symbol.textContent = icon;
    label.append(symbol, title);
    item.append(label);
    for (const finding of entries) {
      const heading = document.createElement('h4');
      if (finding.npcId) heading.append(emblem(finding.npcId));
      heading.append(findingTitle(finding));
      if (finding.id === 'vincent' && vincentNeedsEvidence()) heading.append(vincentPrompt());
      if (!boardPanel.hidden) {
        enableJournalDrag(heading, finding.id);
        heading.append(journalPin(finding));
      }
      item.append(heading);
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
  if (finding) {
    const label = document.createElement('small');
    label.textContent = 'Καταγράφηκε';
    card.append(label);
    card.classList.add('asked');
  }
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
      loadInterrogation(new URLSearchParams({ question: question.id }));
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
    const needsReceipt = npcId === 'vincent' && vincentNeedsEvidence();
    if (needsReceipt) label.append(vincentPrompt());
    const asked = investigation.findings.filter(finding => finding.npcId === npcId);
    const followUp = investigation.questions.some(question => question.npcId === npcId
      && question.requiresEvidence && !asked.some(finding => finding.id === question.id));
    const isNew = asked.some(finding => unreadFindings.has(finding.id));
    const marks = [followUp && !needsReceipt && ['↗', 'Διαθέσιμη συνέχεια'], isNew && ['•', 'Νέο εύρημα'],
      asked.length > 0 && ['✓', 'Κατάθεση καταγράφηκε']].filter(Boolean);
    const markers = document.createElement('span');
    markers.className = 'npc-marks';
    markers.setAttribute('aria-hidden', 'true');
    markers.textContent = marks.map(([symbol]) => symbol).join(' ');
    button.append(markers);
    const descriptions = marks.map(([, description]) => description);
    if (needsReceipt) descriptions.push('Δείξε την απόδειξη στον ' + suspectName('vincent', 'Vincent'));
    button.setAttribute('aria-description', descriptions.join('. '));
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

const carriageNotices = document.querySelector('#carriage-notices');
const noticeByFinding = {
  'simon-access': ['train-suspects', 'Βρέθηκε αντίφαση', true],
  'passenger-identity': ['train-belongings', 'Ταυτότητα επιβεβαιώθηκε'],
  'luggage-transfer-slip': ['train-luggage', 'Βρέθηκε το απόκομμα'],
  'spiez-transfer-receipt': ['train-records', 'Βρέθηκε η απόδειξη'],
  'vincent-spiez': ['train-suspects', 'Βρέθηκε αντίφαση', true]
};
function positionCarriageNotices() {
  for (const group of carriageNotices.children) {
    const marker = document.querySelector('[aria-controls="' + group.dataset.carriage + '"] .carriage-marker');
    const box = marker.getBoundingClientRect();
    const margin = group.offsetWidth / 2 + 8;
    const left = Math.max(margin, Math.min(box.x + box.width / 2, window.innerWidth - margin));
    const top = Math.min(box.bottom + 5, window.innerHeight - group.offsetHeight - 8);
    group.style.left = left + 'px';
    group.style.top = Math.max(8, top) + 'px';
  }
}

function showCarriageNotice(section, message, alert) {
  let group = carriageNotices.querySelector('[data-carriage="' + section + '"]');
  if (!group) {
    group = document.createElement('div');
    group.className = 'carriage-notice-group';
    group.dataset.carriage = section;
    carriageNotices.append(group);
  }
  const notice = document.createElement('div');
  notice.className = 'carriage-notice';
  notice.classList.toggle('contradiction', Boolean(alert));
  const title = document.createElement('span');
  title.textContent = document.querySelector('.train-carriages [aria-controls="' + section + '"]').getAttribute('aria-label');
  const label = document.createElement('strong');
  label.textContent = message;
  notice.append(title, label);
  group.append(notice);
  if (!carriageNotices.matches(':popover-open')) carriageNotices.showPopover();
  positionCarriageNotices();
  setTimeout(() => {
    notice.remove();
    if (!group.childElementCount) group.remove();
    if (!carriageNotices.childElementCount && carriageNotices.matches(':popover-open')) carriageNotices.hidePopover();
  }, 4200);
}

function notifyDiscovery(previous, discovered) {
  const notices = discovered.map(finding => noticeByFinding[finding.id]).filter(Boolean);
  if (!previous.physical.luggageSolved && investigation.physical.luggageSolved) {
    notices.push(['train-luggage', 'Η βαλίτσα άνοιξε']);
  }
  if (!previous.coldTemperatureFound && investigation.coldTemperatureFound) {
    notices.push(['train-records', 'Θερμοκρασία < −2 °C βρέθηκε', true]);
  }
  for (const notice of notices) showCarriageNotice(...notice);
}

window.addEventListener('resize', positionCarriageNotices);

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
  const boardAction = body?.get('board');
  const reportAction = body?.get('report');
  const physicalStatus = document.querySelector(luggagePanel.hidden ? '#identity-feedback' : '#luggage-feedback');
  const requestedNpc = activeNpc;
  if (!quiet) {
    retry.hidden = true;
    status.textContent = 'Φόρτωση καταθέσεων…';
  }
  try {
    const response = await fetch(investigationUrl, {
      signal: AbortSignal.timeout(7000),
      ...(body && { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body })
    });
    if (response.status === 400 && !puzzle && !boardAction && !reportAction) {
      status.textContent = 'Η ερώτηση ή το τεκμήριο δεν είναι διαθέσιμα.';
      return;
    }
    if (response.status === 401 || (response.status === 403 && !body)) {
      const message = response.status === 401
        ? 'Η σύνδεσή σου έληξε. Συνδέσου ξανά από τις Αποστολές.'
        : 'Η έρευνα δεν είναι ενεργή. Επίστρεψε στην επιλογή ρόλων.';
      journalStatus.textContent = message;
      status.textContent = message;
      if (!identityPanel.hidden || !luggagePanel.hidden) physicalStatus.textContent = message;
      retry.hidden = false;
      return;
    }
    if (!response.ok && ![400, 403, 409, 422].includes(response.status)) {
      throw new Error('Interrogation HTTP ' + response.status);
    }
    const previous = investigation;
    investigation = await response.json();
    if (JSON.stringify(previous.physical) !== JSON.stringify(investigation.physical)) {
      renderPhysical(investigation.physical);
    }
    renderExaminedDocuments();
    updateTerminalControls();
    updateBoard(previous.board, boardAction, response.status);
    updateReport(reportAction, response.status);
    if (completionDialog.open) return;
    journalStatus.textContent = '';
    if (puzzle) {
      physicalStatus.textContent = ({
        400: 'Η επιλογή δεν αναγνωρίστηκε.',
        403: 'Αυτή η ενέργεια δεν είναι ακόμα διαθέσιμη στον ρόλο σου.',
        409: 'Έχει ήδη καταγραφεί.',
        422: puzzle === 'luggage' ? 'Η βαλίτσα παραμένει κλειστή.' : 'Δεν ταιριάζουν όλα τα στοιχεία.'
      })[response.status] ?? '';
    }
    const discovered = investigation.findings.filter(finding => !previous.findings.some(item => item.id === finding.id));
    if (previous.canAsk !== undefined) {
      for (const finding of discovered) unreadFindings.add(finding.id);
      updateJournalBadge(discovered);
      notifyDiscovery(previous, discovered);
    }
    if (!journal.hidden && discovered.length) renderJournal();
    if (!evidenceForm.hidden) {
      for (const finding of discovered) {
        evidenceSelect.add(new Option(findingTitle(finding), finding.id));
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
    if (response.status === 409 && !puzzle && !boardAction && !reportAction) {
      evidenceForm.hidden = true;
      status.textContent = 'Ο γύρος έχει ήδη αλλάξει.';
    }
    document.querySelector('#interrogation-role-note').hidden = investigation.canAsk;
    if (investigation.reply) {
      if (activeNpc === requestedNpc) {
        activeQuestion = questionId;
        evidenceForm.hidden = true;
        showDialogue(investigation.reply, trainPanel.open && !suspects.hidden);
      }

    }
    if (questionsChanged || investigation.reply) renderScene();
    if (investigation.reply && activeNpc === requestedNpc && trainPanel.open && !suspects.hidden) dialogue.focus({ preventScroll: true });
  } catch (error) {
    if (puzzle || !identityPanel.hidden || !luggagePanel.hidden) physicalStatus.textContent = 'Η επικοινωνία διακόπηκε.';
    if (boardAction) boardStatus.textContent = 'Ο πίνακας δεν αποθηκεύτηκε. Δοκίμασε ξανά.';
    if (reportAction) reportFeedback.textContent = 'Το πόρισμα δεν αποθηκεύτηκε. Δοκίμασε ξανά.';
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
  boardPanel.hidden = true;
  selectedEvidence = '';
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
  if (trainPanel.open || !boardPanel.hidden) return;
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
    question: evidenceQuestion.id, evidence: evidenceSelect.value
  }));
});

const identityPanel = document.querySelector('#train-belongings');
const luggagePanel = document.querySelector('#train-luggage');
const documents = document.querySelector('#alps-documents');
const compare = document.querySelector('#compare-documents');
const fieldLabels = { birth: 'Ημερομηνία γέννησης', signature: 'Υπογραφή', health: 'Υγεία και φάρμακο' };

function selectedFields(card) {
  return Array.from(card?.querySelectorAll('[aria-pressed="true"]') ?? [], button => button.dataset.field).join(',');
}

const signatures = {
  white: ['M7 29q9-22 8-7t13-2q3-6 2 3t18-4l22 4 M20 34l48-4', 'Πλατιά υπογραφή με μία γραμμή από κάτω'],
  blue: ['M6 22q19-22 16-9t-6 17q-2 7 11 2l9-10q4-8 9 2l15 3', 'Στρογγυλή υπογραφή χωρίς γραμμή'],
  silver: ['M7 29q9-22 8-7t13-2q3-6 2 3t18-4l22 4 M20 34l48-4 M27 39l37-2', 'Πλατιά υπογραφή με δύο γραμμές από κάτω']
};

function documentSignature(value) {
  const [shape, description] = signatures[value];
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  const path = document.createElementNS(ns, 'path');
  svg.setAttribute('viewBox', '0 0 80 46');
  svg.setAttribute('role', 'img');
  svg.setAttribute('aria-label', description);
  svg.classList.add('document-imprint');
  path.setAttribute('d', shape);
  svg.append(path);
  return svg;
}

function renderDocuments(records) {
  documents.replaceChildren(...records.map(record => {
    const card = document.createElement('article');
    const reference = record.id === 'passenger';
    card.className = 'alps-document';
    card.dataset.record = record.id;
    const provenance = document.createElement('span');
    provenance.className = 'document-provenance';
    provenance.textContent = reference ? 'Ιατρικό βιβλιάριο' : 'Εγγραφή αρχείου ταυτοποίησης';
    const title = document.createElement('h4');
    title.textContent = record.title;
    const fields = document.createElement('div');
    fields.className = 'alps-document-fields';
    for (const [field, label] of Object.entries(fieldLabels)) {
      const button = document.createElement(reference ? 'div' : 'button');
      if (reference) {
        button.className = 'document-reference';
      } else {
        button.type = 'button';
        button.dataset.field = field;
        button.setAttribute('aria-pressed', 'false');
      }
      const caption = document.createElement('small');
      caption.textContent = label;
      button.append(caption);
      button.append(field === 'signature' ? documentSignature(record.signature) : record[field]);
      fields.append(button);
    }
    card.append(provenance, title, fields);
    return card;
  }));
}

function updateCompare() {
  const archive = selectedFields(documents.querySelector('[data-selected]'));
  compare.disabled = investigation.physical.identitySolved || archive !== Object.keys(fieldLabels).join(',');
}

documents.addEventListener('click', event => {
  const button = event.target.closest('button');
  if (!button) return;
  const card = button.closest('[data-record]');
  if (!card.hasAttribute('data-selected')) {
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
    archive: selectedFields(archive)
  }));
});

function renderPhysical(state) {
  document.querySelector('#identity-content').hidden = !state.canIdentify;
  document.querySelector('#identity-locked').hidden = state.canIdentify;
  if (state.documents.length && !documents.firstElementChild) renderDocuments(state.documents);
  for (const id of ['search-warrant', 'luggage-transfer-slip']) {
    document.querySelector('[data-examine="' + id + '"]').hidden = !state.identitySolved;
  }
  updateCompare();
  for (const button of documents.querySelectorAll('button')) button.disabled = state.identitySolved;

  document.querySelector('#luggage-content').hidden = !state.canOpenLuggage;
  document.querySelector('#luggage-locked').hidden = state.canOpenLuggage;
  document.querySelector('#luggage-lock').hidden = state.luggageSolved;
  document.querySelector('#luggage-documents').hidden = !state.luggageSolved;
  document.querySelector('#luggage-tag').textContent = state.bagTag;
  document.querySelector('#luggage-hint').hidden = !state.codeHint;
}

function renderExaminedDocuments() {
  for (const button of document.querySelectorAll('[data-examine]')) {
    if (button.disabled) continue;
    const finding = investigation.findings.find(item => item.id === button.dataset.examine);
    if (!finding) continue;
    const source = document.createElement('p');
    source.className = 'alps-evidence-card';
    source.textContent = finding.statement;
    button.after(source);
    if (button === document.activeElement) {
      source.tabIndex = -1;
      source.focus();
    }
    button.disabled = true;
  }
}

for (const button of document.querySelectorAll('[data-examine]')) {
  button.addEventListener('click', () => loadInterrogation(new URLSearchParams({
    puzzle: 'examine', record: button.dataset.examine
  })));
}

const wheels = document.querySelector('#luggage-wheels');
for (let index = 0; index < 4; index++) {
  const wheel = document.createElement('div');
  wheel.className = 'luggage-wheel';
  const digit = document.createElement('span');
  let value = 0;
  digit.textContent = '0';
  digit.tabIndex = 0;
  digit.setAttribute('role', 'spinbutton');
  digit.setAttribute('aria-label', 'Ψηφίο ' + (index + 1));
  digit.setAttribute('aria-valuemin', '0');
  digit.setAttribute('aria-valuemax', '9');
  digit.setAttribute('aria-valuenow', '0');

  function rotate(step) {
    value = (value + step + 10) % 10;
    digit.textContent = value;
    digit.setAttribute('aria-valuenow', value);
    if (!reducedMotion.matches) {
      digit.getAnimations().forEach(animation => animation.cancel());
      digit.animate([{ transform: 'translateY(' + (step * 35) + '%)', opacity: .35 },
        { transform: 'translateY(0)', opacity: 1 }], 140);
    }
  }

  for (const step of [1, -1]) {
    const button = document.createElement('button');
    button.type = 'button';
    button.textContent = step > 0 ? '▴' : '▾';
    button.setAttribute('aria-label', (step > 0 ? 'Αύξηση' : 'Μείωση') + ' ψηφίου ' + (index + 1));
    button.addEventListener('click', () => rotate(step));
    wheel.append(button);
  }
  digit.addEventListener('keydown', event => {
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
    event.preventDefault();
    rotate(event.key === 'ArrowUp' ? 1 : -1);
  });
  let lastScroll = 0;
  wheel.addEventListener('wheel', event => {
    if (!event.deltaY) return;
    event.preventDefault();
    if (event.timeStamp - lastScroll < 120) return;
    lastScroll = event.timeStamp;
    rotate(event.deltaY < 0 ? 1 : -1);
  }, { passive: false });
  let startY;
  digit.addEventListener('pointerdown', event => {
    startY = event.clientY;
    digit.setPointerCapture(event.pointerId);
  });
  digit.addEventListener('pointerup', event => {
    const distance = startY - event.clientY;
    if (Math.abs(distance) >= 16) rotate(Math.sign(distance));
  });
  wheel.children[0].after(digit);
  wheels.append(wheel);
}

document.querySelector('#luggage-lock').addEventListener('submit', event => {
  event.preventDefault();
  const code = Array.from(wheels.querySelectorAll('[role="spinbutton"]'), digit => digit.textContent).join('');
  loadInterrogation(new URLSearchParams({ puzzle: 'luggage', code }));
});

setInterval(() => {
  if (!document.hidden && !completionDialog.open) loadInterrogation(undefined, true);
}, 1100);
document.addEventListener('visibilitychange', () => {
  updateTrainPlayback();
  if (!document.hidden && !completionDialog.open) loadInterrogation(undefined, true);
});

const terminalStatus = document.querySelector('#terminal-feedback');
const terminalWeather = document.querySelector('#terminal-weather');
const terminalReadings = document.querySelector('#terminal-readings');
const terminalStation = document.querySelector('#terminal-station-result');
const terminalReceipt = document.querySelector('#terminal-receipt');
const terminalStop = document.querySelector('#terminal-stop');
const terminalHours = document.querySelector('#terminal-hours');

function updateTerminalControls() {
  document.querySelector('#alps-terminal').hidden = !investigation.canResearch;
  document.querySelector('#terminal-role').hidden = investigation.canResearch;
  const receipt = investigation.findings.find(finding => finding.id === 'spiez-transfer-receipt');
  document.querySelector('#terminal-search').hidden = Boolean(receipt) || !terminalReadings.hidden;
  terminalWeather.hidden = Boolean(receipt) || !investigation.stationVerified || !terminalReadings.hidden;
  terminalReadings.hidden ||= Boolean(receipt);
  terminalReceipt.hidden = !receipt;
  if (receipt && !terminalReceipt.firstElementChild) {
    const title = document.createElement('strong');
    title.textContent = receipt.npc;
    const detail = document.createElement('p');
    detail.textContent = receipt.statement;
    terminalReceipt.append(title, detail);
  }
}

function submitTerminal(body) {
  return fetch(investigationUrl.replace('/interrogation', '/terminal'), {
    method: 'POST', signal: AbortSignal.timeout(8000),
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body
  });
}

terminalHours.addEventListener('change', async event => {
  if (event.target.name !== 'hour') return;
  try {
    const response = await submitTerminal(new URLSearchParams({ action: 'temperature', hour: event.target.value }));
    if (response.ok) void loadInterrogation(undefined, true);
  } catch {
    terminalStatus.textContent = 'Η επικοινωνία διακόπηκε. Δοκίμασε ξανά.';
  }
});

let terminalBusy = false;

for (const action of ['search', 'weather', 'transfer']) {
  const form = document.querySelector('#terminal-' + action);
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (terminalBusy) return;
    terminalBusy = true;
    const submit = event.submitter ?? form.querySelector('button');
    const body = new URLSearchParams(new FormData(form, submit));
    submit.disabled = true;
    terminalStatus.textContent = 'Αναζήτηση…';
    body.set('action', action);
    try {
      const response = await submitTerminal(body);
      if (!response.ok) {
        terminalStatus.textContent = ({
          403: 'Το τερματικό είναι διαθέσιμο στον Αναλυτή.',
          409: 'Η έρευνα άλλαξε ή το εύρημα έχει ήδη καταγραφεί.',
          422: 'Έλεγξε την ώρα άφιξης και τον κανόνα παραλαβής.',
          503: 'Η υπηρεσία δεν είναι διαθέσιμη για αυτή την αναζήτηση. Δοκίμασε ξανά.'
        })[response.status] || 'Η αναζήτηση δεν ολοκληρώθηκε.';
        return;
      }
      const result = await response.json();
      terminalStatus.textContent = '';
      if (action === 'search') {
        terminalWeather.hidden = !result.verified;
        terminalReadings.hidden = true;
        terminalStation.textContent = result.verified ? '✓ ' + result.station : '';
        if (!result.verified) terminalStatus.textContent = 'Δεν βρέθηκε ο σταθμός του σημειώματος.';
      } else if (action === 'weather') {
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
        terminalHours.replaceChildren(...rows);
        terminalReadings.hidden = false;
        if (window.matchMedia('(max-width: 42rem)').matches) terminalStop.open = false;
        updateTerminalControls();
        rows[0].querySelector('input').focus({ preventScroll: true });
        void loadInterrogation(undefined, true);
      } else {
        terminalStatus.textContent = 'Ζήτησε από τον Ανακριτή να δείξει την απόδειξη στον ' + suspectName('vincent', 'Vincent') + '.';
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


const boardPanel = document.querySelector('#evidence-board');
const boardButton = document.querySelector('#open-evidence-board');
const boardSurface = document.querySelector('#evidence-surface');
const boardCards = document.querySelector('#evidence-cards');
const boardThreads = document.querySelector('#evidence-threads');
const boardNotes = document.querySelector('#evidence-notes');
const boardStatus = document.querySelector('#evidence-status');
let selectedEvidence = '';

function boardEdit(action, id, fields = {}) {
  void loadInterrogation(new URLSearchParams({ board: action, id, ...fields }));
}

function boardTitle(item) {
  return item.name ?? findingTitle(item);
}

function enableJournalDrag(element, id) {
  element.draggable = !Object.hasOwn(investigation.board.cards, id);
  element.addEventListener('dragstart', event => {
    event.dataTransfer.setData('text/plain', id);
    event.dataTransfer.effectAllowed = 'copy';
  });
}

function journalPin(finding) {
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'journal-pin';
  button.dataset.pin = finding.id;
  button.textContent = '+';
  button.setAttribute('aria-label', 'Καρφίτσωσε ' + boardTitle(finding));
  button.disabled = Object.hasOwn(investigation.board.cards, finding.id);
  button.addEventListener('click', () => {
    const offset = Object.keys(investigation.board.cards).length * 115;
    boardEdit('pin', finding.id, { x: 90 + offset % 800, y: 70 + offset % 720 });
  });
  return button;
}

function boardPosition(clientX, clientY) {
  const box = boardCards.getBoundingClientRect();
  const card = boardCards.firstElementChild;
  const css = getComputedStyle(boardSurface);
  const width = card?.offsetWidth ?? parseFloat(css.getPropertyValue('--evidence-card-width'));
  const height = card?.offsetHeight ?? parseFloat(css.getPropertyValue('--evidence-card-height'));
  const normalize = (point, offset, size, item) =>
    Math.min(1000, Math.max(0, Math.round(1000 * (point - offset - item / 2) / Math.max(1, size - item))));
  return {x: normalize(clientX, box.x, box.width, width), y: normalize(clientY, box.y, box.height, height)};
}

function positionCard(card, position) {
  card.style.setProperty('--pin-x', position.x / 1000);
  card.style.setProperty('--pin-y', position.y / 1000);
}

function boardNotesToDisplay() {
  return investigation.board.notes.filter(note => note.id !== 'main-suspect');
}

function threadEndpoints(first, second) {
  const center = ({ left, right, top, bottom }) => [(left + right) / 2, (top + bottom) / 2];
  const a = center(first);
  const b = center(second);
  const edge = (rect, [x, y], [targetX, targetY]) => {
    const dx = targetX - x;
    const dy = targetY - y;
    const scale = Math.max(Math.abs(dx) / (rect.right - x), Math.abs(dy) / (rect.bottom - y));
    return scale ? [x + dx / scale, y + dy / scale] : [x, y];
  };
  return [edge(first, a, b), edge(second, b, a)];
}

function notePin(start, end, width, height, surface, occupied) {
  const point = fraction => start.map((value, axis) => value + fraction * (end[axis] - value));
  const fits = ([x, y]) => {
    const left = x - width / 2;
    const right = x + width / 2;
    const bottom = y + height;
    return left >= 0 && right <= surface.width && y >= 0 && bottom <= surface.height &&
      occupied.every(card => right + 4 <= card.left || left - 4 >= card.right ||
        bottom + 4 <= card.top || y - 4 >= card.bottom);
  };

  // Slide the pin along the straight thread to find room for the label.
  const middle = point(.5);
  if (fits(middle)) return middle;
  for (let step = 1; step <= 9; step++) {
    for (const direction of [-1, 1]) {
      const pin = point(.5 + direction * step * .05);
      if (fits(pin)) return pin;
    }
  }
  return middle;
}

function visibleConnections(confirmed, bounds) {
  const unique = new Map();
  for (const { first, second } of confirmed) {
    if (bounds.has(first) && bounds.has(second)) unique.set([first, second].sort().join('/'), [first, second]);
  }
  return [...unique.values()];
}

function drawThreads() {
  const box = boardCards.getBoundingClientRect();
  const bounds = new Map(Array.from(boardCards.children, card => {
    const rect = card.getBoundingClientRect();
    return [card.dataset.evidence, {
      left: rect.left - box.left, right: rect.right - box.left,
      top: rect.top - box.top, bottom: rect.bottom - box.top
    }];
  }));
  const confirmed = investigation.board.connections;
  for (const [index, note] of boardNotesToDisplay().entries()) {
    const support = confirmed.find(({ first, second }) =>
      note.anchors.includes(first) && note.anchors.includes(second) && bounds.has(first) && bounds.has(second));
    if (!support) continue;
    const [start, end] = threadEndpoints(bounds.get(support.first), bounds.get(support.second));
    const element = boardNotes.children[index];
    const width = element.offsetWidth;
    const height = element.offsetHeight;
    const [x, y] = notePin(start, end, width, height, box, [...bounds.values()]);
    element.style.left = x + 'px';
    element.style.top = (y + height / 2) + 'px';
    bounds.set(note.id, { left: x - width / 2, right: x + width / 2, top: y, bottom: y + height });
  }

  boardThreads.replaceChildren(...visibleConnections(confirmed, bounds).map(([first, second]) => {
    const [start, end] = threadEndpoints(bounds.get(first), bounds.get(second));
    const line = document.createElementNS('http://www.w3.org/2000/svg', 'line');
    line.setAttribute('x1', start[0]);
    line.setAttribute('y1', start[1]);
    line.setAttribute('x2', end[0]);
    line.setAttribute('y2', end[1]);
    line.dataset.first = first;
    line.dataset.second = second;
    return line;
  }));
  highlightThreads();
}

function highlightThreads() {
  for (const line of boardThreads.children) {
    line.classList.toggle('is-selected',
      line.dataset.first === selectedEvidence || line.dataset.second === selectedEvidence);
  }
}

function selectBoardNode(id) {
  if (selectedEvidence && selectedEvidence !== id) {
    const choices = [selectedEvidence, id];
    const linked = investigation.board.connections.some(edge =>
      choices.includes(edge.first) && choices.includes(edge.second));
    boardEdit(linked ? 'unlink' : 'link', selectedEvidence, { other: id });
    selectedEvidence = '';
  } else {
    selectedEvidence = selectedEvidence ? '' : id;
  }
  for (const control of boardPanel.querySelectorAll('[data-board-node]')) {
    control.setAttribute('aria-pressed', String(control.dataset.boardNode === selectedEvidence));
  }
  highlightThreads();
}

function boardCard(finding, position) {
  const card = document.createElement('article');
  card.className = 'evidence-card';
  if (finding.name) {
    card.classList.add('evidence-person');
    card.dataset.npc = finding.npcId;
  }
  card.dataset.evidence = finding.id;
  positionCard(card, position);
  const choose = document.createElement('button');
  choose.type = 'button';
  choose.className = 'evidence-select';
  choose.dataset.boardNode = finding.id;
  choose.setAttribute('aria-pressed', String(selectedEvidence === finding.id));
  const icon = emblem(finding.npcId || 'journal');
  if (finding.id === 'person-vincent' && investigation.board.accusationUnlocked) {
    card.classList.add('evidence-main-suspect');
    const label = document.createElement('span');
    const status = document.createElement('small');
    status.textContent = 'κύριος ύποπτος';
    label.append(boardTitle(finding), status);
    choose.append(icon, label);
  } else {
    choose.append(icon, boardTitle(finding));
  }
  if (finding.statement) choose.title = finding.statement;
  const remove = document.createElement('button');
  remove.type = 'button';
  remove.className = 'evidence-remove';
  remove.textContent = '×';
  remove.setAttribute('aria-label', 'Αφαίρεσε ' + boardTitle(finding));
  remove.addEventListener('click', () => boardEdit('remove', finding.id));
  card.append(choose, remove);
  let dragged = false;
  choose.addEventListener('click', () => {
    if (!dragged) selectBoardNode(finding.id);
  });
  choose.addEventListener('keydown', event => {
    const movement = { ArrowLeft: [-45, 0], ArrowRight: [45, 0], ArrowUp: [0, -45], ArrowDown: [0, 45] };
    const delta = movement[event.key];
    if (!delta) return;
    event.preventDefault();
    dragged = false;
    const clamp = value => Math.max(0, Math.min(1000, value));
    boardEdit('move', finding.id, { x: clamp(position.x + delta[0]), y: clamp(position.y + delta[1]) });
  });
  choose.addEventListener('pointerdown', event => {
    if (event.button !== 0) return;
    dragged = false;
    const startX = event.clientX;
    const startY = event.clientY;
    const original = card.getBoundingClientRect();
    let next = position;
    choose.setPointerCapture(event.pointerId);
    choose.onpointermove = move => {
      const dx = move.clientX - startX;
      const dy = move.clientY - startY;
      if (!dragged && Math.hypot(dx, dy) < 6) return;
      dragged = true;
      next = boardPosition(original.x + original.width / 2 + dx, original.y + original.height / 2 + dy);
      positionCard(card, next);
      drawThreads();
    };
    choose.onpointerup = () => {
      choose.onpointermove = null;
      if (dragged) boardEdit('move', finding.id, next);
    };
    choose.onpointercancel = () => {
      choose.onpointermove = null;
      positionCard(card, position);
      drawThreads();
    };
  });
  return card;
}

function renderBoard() {
  const { cards, accusationUnlocked } = investigation.board;
  const notes = boardNotesToDisplay();
  const active = document.activeElement;
  const focus = active.closest('[data-evidence]')?.dataset.evidence ?? active.dataset.boardNode;
  const wasRemoving = active.classList.contains('evidence-remove');
  const items = new Map([...investigation.findings, ...investigation.people].map(item => [item.id, item]));
  if (!Object.hasOwn(cards, selectedEvidence) && !notes.some(note => note.id === selectedEvidence)) {
    selectedEvidence = '';
  }
  boardCards.replaceChildren(...Object.entries(cards).map(([id, position]) => boardCard(items.get(id), position)));
  boardNotes.replaceChildren(...notes.map(note => {
    const element = document.createElement('button');
    element.className = 'evidence-note';
    element.textContent = note.label;
    element.type = 'button';
    element.dataset.boardNode = note.id;
    element.setAttribute('aria-pressed', String(selectedEvidence === note.id));
    element.addEventListener('click', () => selectBoardNode(note.id));
    return element;
  }));
  if (focus) {
    const card = Array.from(boardCards.children).find(item => item.dataset.evidence === focus);
    const control = Array.from(boardNotes.children).find(item => item.dataset.boardNode === focus);
    (card?.children[wasRemoving ? 1 : 0] ?? control ?? document.querySelector('#evidence-board-title'))
      .focus({ preventScroll: true });
  }
  document.querySelector('#evidence-ready').hidden = !accusationUnlocked;
  drawThreads();
}

function updateBoard(previous, action, statusCode) {
  const board = investigation.board;
  boardButton.hidden = !board;
  if (!board) return;
  if (previous) {
    for (const note of board.notes) {
      if (!previous.notes.some(item => item.id === note.id)) showCarriageNotice('train-records', note.label);
    }
  }
  if (boardPanel.hidden) return;
  if (action) {
    boardStatus.textContent = {
      409: 'Ο πίνακας έχει ήδη ενημερωθεί.',
      422: action === 'link' ? 'Τα τεκμήρια δεν συνδέονται.' : 'Το τεκμήριο δεν είναι διαθέσιμο.'
    }[statusCode] ?? '';
  }
  if (action || JSON.stringify(previous) !== JSON.stringify(board)) {
    const pinned = document.activeElement.dataset.pin;
    renderBoard();
    renderJournal();
    if (pinned) {
      const pin = Array.from(journal.querySelectorAll('[data-pin]')).find(button => button.dataset.pin === pinned);
      const card = Array.from(boardCards.children).find(item => item.dataset.evidence === pinned);
      (pin && !pin.disabled ? pin : card?.firstElementChild)?.focus({ preventScroll: true });
    }
  }
}

boardButton.addEventListener('click', () => {
  if (!investigation.board) return;
  trainPanel.close();
  boardPanel.hidden = false;
  journal.hidden = false;
  journalButton.setAttribute('aria-expanded', 'true');
  renderJournal();
  renderBoard();
  document.querySelector('#evidence-board-title').focus();
});
function closeBoard() {
  closeJournal();
  boardButton.focus();
}
document.querySelector('#close-evidence-board').addEventListener('click', closeBoard);
boardPanel.addEventListener('keydown', event => {
  if (event.key === 'Escape') closeBoard();
});
boardSurface.addEventListener('dragover', event => event.preventDefault());
boardSurface.addEventListener('drop', event => {
  event.preventDefault();
  const id = event.dataTransfer.getData('text/plain');
  if ([...investigation.findings, ...investigation.people].some(item => item.id === id)) {
    boardEdit('pin', id, boardPosition(event.clientX, event.clientY));
  }
});
window.addEventListener('resize', () => {
  if (!boardPanel.hidden) drawThreads();
});

const caseBrief = document.querySelector('#train-case-brief');
document.querySelector('#open-case-brief').addEventListener('click', () => {
  caseBrief.showModal();
  if (carriageNotices.matches(':popover-open')) {
    carriageNotices.hidePopover();
    carriageNotices.showPopover();
  }
});
const reportButton = document.querySelector('#evidence-ready');
const reportDialog = document.querySelector('#alps-report');
const reportForm = document.querySelector('#alps-report-form');
const reportSuspects = document.querySelector('#alps-report-suspects');
const reportFeedback = document.querySelector('#alps-report-feedback');
const reportSubmit = reportForm.querySelector('button[type="submit"]');
const completionDialog = document.querySelector('#alps-completion');

function formatAlpsDuration(seconds) {
  const hours = Math.floor(seconds / 3600);
  const minutes = Math.floor(seconds / 60) % 60;
  const remainder = String(seconds % 60).padStart(2, '0');
  return hours ? hours + ':' + String(minutes).padStart(2, '0') + ':' + remainder : minutes + ':' + remainder;
}

function updateReport(action, statusCode) {
  const { report, people } = investigation;
  if (report?.durationSeconds != null && !completionDialog.open) {
    for (const dialog of [reportDialog, trainPanel, caseBrief]) {
      if (dialog.open) dialog.close();
    }
    closeJournal();
    if (carriageNotices.matches(':popover-open')) carriageNotices.hidePopover();
    document.querySelector('#alps-responsible').textContent = people.find(person => person.id === report.suspect).name;
    document.querySelector('#alps-duration').textContent = formatAlpsDuration(report.durationSeconds);
    completionDialog.showModal();
    return;
  }
  if (!reportDialog.open) return;
  if (!report) {
    reportDialog.close();
    boardStatus.textContent = 'Ολοκλήρωσε ξανά τις συνδέσεις για να ανοίξεις το πόρισμα.';
    document.querySelector('#evidence-board-title').focus();
    return;
  }
  for (const option of reportSuspects.querySelectorAll('input')) {
    option.checked = option.value === report.suspect;
  }
  reportSubmit.disabled = !report.suspect;
  if (action || statusCode === undefined || reportFeedback.dataset.review !== String(report.needsReview)) {
    reportFeedback.dataset.review = String(report.needsReview);
    reportFeedback.textContent = action && statusCode === 409
      ? 'Η ομάδα άλλαξε την επιλογή. Έλεγξέ την και δοκίμασε ξανά.'
      : (report.needsReview ? 'Επανεξέτασε τα στοιχεία και διάλεξε ξανά.' : '');
  }
}

reportButton.addEventListener('click', () => {
  if (!investigation.report) return;
  reportDialog.querySelectorAll('dd').forEach((entry, index) => {
    entry.textContent = investigation.reportSummary[index];
  });
  reportSuspects.replaceChildren(...investigation.people.map(person => {
    const label = document.createElement('label');
    label.dataset.npc = person.npcId;
    const radio = document.createElement('input');
    radio.type = 'radio';
    radio.name = 'suspect';
    radio.value = person.id;
    label.append(radio, emblem(person.npcId), person.name);
    return label;
  }));
  reportDialog.showModal();
  updateReport();
});

reportSuspects.addEventListener('change', event => {
  const suspect = event.target.value;
  updateReport();
  void loadInterrogation(new URLSearchParams({ report: 'select', suspect }), true);
});
reportForm.addEventListener('submit', event => {
  event.preventDefault();
  const suspect = investigation.report?.suspect;
  if (suspect) void loadInterrogation(new URLSearchParams({ report: 'submit', suspect }), true);
});
completionDialog.addEventListener('cancel', event => event.preventDefault());

void loadInterrogation(undefined, true).then(() => {
  if (!completionDialog.open && !caseBrief.open) caseBrief.showModal();
});
