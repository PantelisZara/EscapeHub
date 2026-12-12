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
  journalUnread.hidden = unreadFindings.size === 0 || (trainPanel.open && !journal.hidden);
  journalButton.setAttribute('aria-description', unreadFindings.size ? 'Νέα ευρήματα' : '');
}

function openTrainPanel(trigger, title) {
  if (trainPanel.open && panelTrigger === trigger) return;
  if (trainPanel.open && panelTrigger === journalButton) markJournalRead();
  const section = document.getElementById(trigger.getAttribute('aria-controls'));
  panelTrigger = trigger;
  panelTitle.textContent = title;
  for (const panelSection of panelSections) panelSection.hidden = panelSection !== section;
  feedback.hidden = section !== suspects && section !== journal;
  finishDialogue();
  if (!trainPanel.open) trainPanel.show();
  trainPanel.scrollTop = 0;
  trainPanel.querySelector('header button').focus({ preventScroll: true });
  if (section === journal) {
    updateJournalBadge();
    renderJournal();
  }
  if (!feedback.hidden) loadInterrogation();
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
  evidenceSpeaker.replaceChildren(emblem(selected.npcId), selected.npc);
}

function renderJournal() {
  const { findings } = investigation;
  document.querySelector('#journal-empty').hidden = findings.length > 0;
  document.querySelector('#journal-count').textContent = findings.length === 1
    ? '1 καταγραφή' : findings.length + ' καταγραφές';
  const groups = new Map();
  for (const finding of findings) {
    if (!groups.has(finding.npcId)) groups.set(finding.npcId, []);
    groups.get(finding.npcId).push(finding);
  }
  document.querySelector('#interrogation-findings').replaceChildren(...Array.from(groups, ([npcId, entries]) => {
    const item = document.createElement('li');
    item.dataset.npc = npcId;
    const label = document.createElement('h3');
    label.append(emblem(npcId), entries[0].npc);
    item.append(label);
    for (const finding of entries) {
      const statement = document.createElement('p');
      statement.textContent = finding.statement;
      if (finding.contradiction || unreadFindings.has(finding.id)) {
        const tag = document.createElement('small');
        tag.textContent = finding.contradiction ? 'Επιβεβαιωμένη αντίφαση' : 'Νέο εύρημα';
        if (finding.contradiction) tag.classList.add('contradiction');
        statement.prepend(tag);
      }
      item.append(statement);
    }
    return item;
  }));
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
    if (loading) return;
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
  document.querySelector('#interrogation-role').hidden = activeNpc !== 'thomas';
  questionsPanel.replaceChildren(...available.map(question => questionCard(question, findings)));
  const blocked = available.find(question => question.blocked);
  if (blocked) {
    const reconsider = document.createElement('button');
    reconsider.type = 'button';
    reconsider.className = 'secondary-button';
    reconsider.textContent = 'Επανεξέτασε τι μπορούσε να γνωρίζει';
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

async function loadInterrogation(body) {
  if (loading) return;
  loading = true;
  refresh.disabled = true;
  trainPanel.setAttribute('aria-busy', 'true');
  const questionId = body?.get('question');
  const requestedNpc = activeNpc;
  retry.hidden = true;
  status.classList.remove('finding-notice', 'contradiction');
  status.textContent = 'Φόρτωση καταθέσεων…';
  try {
    const response = await fetch(investigationUrl, body ? {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body
    } : {});
    if (response.status === 400) {
      status.textContent = 'Η ερώτηση ή το τεκμήριο δεν είναι διαθέσιμα.';
      return;
    }
    if (response.status === 401 || response.status === 403) {
      status.textContent = response.status === 401
        ? 'Η σύνδεσή σου έληξε. Συνδέσου ξανά από τις Αποστολές.'
        : 'Η έρευνα δεν είναι ενεργή. Επίστρεψε στην επιλογή ρόλων.';
      retry.hidden = false;
      return;
    }
    if (!response.ok && response.status !== 409) throw new Error('Interrogation HTTP ' + response.status);
    const previous = investigation;
    investigation = await response.json();
    if (previous.canAsk !== undefined) {
      const discovered = investigation.findings.filter(finding => !previous.findings.some(item => item.id === finding.id));
      for (const finding of discovered) unreadFindings.add(finding.id);
      updateJournalBadge(discovered);
    }
    const followUp = investigation.questions.some(question => question.requiresEvidence
      && !investigation.findings.some(finding => finding.id === question.id));
    suspectCarriage.toggleAttribute('data-follow-up', followUp);
    suspectCarriage.setAttribute('aria-description', followUp ? 'Διαθέσιμη συνέχεια στην ανάκριση' : '');
    renderNpcs();
    if (!journal.hidden) renderJournal();
    status.textContent = '';
    if (response.status === 409) {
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
    renderScene();
    if (investigation.reply && activeNpc === requestedNpc && trainPanel.open && !suspects.hidden) dialogue.focus({ preventScroll: true });
  } catch (error) {
    console.warn('Alps interrogation request failed:', error);
    status.textContent = 'Η επικοινωνία διακόπηκε. Ανανέωσε τις καταθέσεις.';
    retry.hidden = false;
  } finally {
    refresh.disabled = false;
    trainPanel.removeAttribute('aria-busy');
    loading = false;
  }
}

function markJournalRead() {
  unreadFindings.clear();
  updateJournalBadge();
  renderNpcs();
}

journalButton.addEventListener('click', () => openTrainPanel(journalButton, 'Ημερολόγιο έρευνας'));
trainPanel.addEventListener('close', () => {
  if (trainPanel.open) return;
  if (panelTrigger === journalButton) markJournalRead();
  finishDialogue();
  panelTrigger?.focus({ preventScroll: true });
});
trainPanel.addEventListener('keydown', event => {
  if (event.key === 'Escape') trainPanel.close();
});
retry.addEventListener('click', () => loadInterrogation());
dialogue.addEventListener('click', finishDialogue);
reducedMotion.addEventListener('change', event => { if (event.matches) finishDialogue(); });
refresh.addEventListener('click', () => loadInterrogation());
evidenceSelect.addEventListener('change', updateEvidenceSpeaker);
evidenceForm.addEventListener('submit', event => {
  event.preventDefault();
  loadInterrogation(new URLSearchParams({
    question: evidenceQuestion.id, revision: evidenceQuestion.revision, evidence: evidenceSelect.value
  }));
});
loadInterrogation();
