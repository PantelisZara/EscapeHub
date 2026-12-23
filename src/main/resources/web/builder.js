const $ = selector => document.querySelector(selector);
const sections = ['library', 'editor', 'game'];
const status = $('#builder-status');
const types = { code: 'Κωδικός', sequence: 'Ακολουθία', match: 'Αντιστοίχιση',
  morse: 'Μορς', lock: 'Κλειδαριά', documents: 'Σύγκριση εγγράφων' };
const art = { lighthouse: '/lighthouse.png', alps: '/alps-train.webp' };
let templates = [];
let draft;
let draftCode = '';
let game;
let mode = 'solo';
let active = -1;
let submitting = false;
let gameRequest = false;
let pendingSubmission;
let previewDefinition;
let previewLoading = false;
let formatHintId = 0;

function element(tag, label, className) {
  const node = document.createElement(tag);
  if (label != null) node.textContent = label;
  if (className) node.className = className;
  return node;
}

function control(label, action, className = 'secondary-button') {
  const button = element('button', label, className);
  button.type = 'button';
  button.addEventListener('click', action);
  return button;
}

function show(name) {
  sections.forEach(section => {
    $('#builder-' + section).hidden = section !== name;
  });
  status.textContent = '';
}

async function request(path, fields) {
  const response = await fetch(path, {
    signal: AbortSignal.timeout(8000),
    ...(fields && { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams(fields) })
  });
  if (response.status === 401) location.href = '/login';
  return { status: response.status, data: await response.json() };
}

function errorMessage(code) {
  return ({
    400: 'Έλεγξε τα στοιχεία σου.',
    403: 'Χρειάζεται ομάδα με 2–4 παίκτες.',
    404: 'Η αποστολή δεν είναι διαθέσιμη.',
    409: 'Η αποστολή δεν είναι έτοιμη. Για ομαδικό παιχνίδι ξεκινά ο δημιουργός της ομάδας.',
    422: 'Έλεγξε τα στοιχεία και τις λύσεις των γρίφων.',
    503: 'Προσωρινό πρόβλημα αποθήκευσης. Δοκίμασε ξανά.'
  })[code] || 'Η ενέργεια δεν ολοκληρώθηκε.';
}

function setLibraryBusy(busy) {
  $('#builder-library').inert = busy;
  $('#builder-home').disabled = busy;
}

async function loadLibrary(notice = '') {
  game = undefined;
  pendingSubmission = undefined;
  show('library');
  setLibraryBusy(true);
  try {
    const { data, status: code } = await request('/api/builder');
    if (code !== 200) throw new Error(errorMessage(code));
    templates = data.templates;
    document.querySelectorAll('[data-template]').forEach(button => { button.disabled = false; });
    $('#builder-empty').hidden = data.missions.length > 0;
    $('#builder-team').textContent = data.team
      ? 'Η ομάδα σου: ' + data.team
      : 'Για ομαδικό παιχνίδι δημιούργησε ή διάλεξε ομάδα.';
    $('#builder-missions').replaceChildren(...data.missions.map(missionCard));
    status.textContent = notice;
    if (notice) status.scrollIntoView({ block: 'center' });
  } catch (error) {
    status.textContent = [notice, error.message].filter(Boolean).join(' ');
    if (notice) status.scrollIntoView({ block: 'center' });
  } finally {
    setLibraryBusy(false);
  }
}

function missionCard(saved) {
  const card = element('article', null, 'builder-mission');
  const label = element('div');
  label.append(element('h3', saved.definition.title),
    element('small', (saved.published ? 'Δημοσιευμένη' : 'Προσχέδιο') + ' • ' + saved.code,
      'builder-muted'));
  const actions = element('div', null, 'builder-card-actions');
  actions.append(control('Αντιγραφή κωδικού', async () => {
    try {
      await navigator.clipboard.writeText(saved.code);
      status.textContent = 'Ο κωδικός αντιγράφηκε.';
    } catch {
      status.textContent = 'Κωδικός: ' + saved.code;
    }
  }));
  actions.append(control('Δημιουργία αντιγράφου', async () => {
    setLibraryBusy(true);
    try {
      const definition = structuredClone(saved.definition);
      definition.title = 'Αντίγραφο — ' + definition.title.slice(0, 68);
      const result = await request('/api/builder', { action: 'create', definition: JSON.stringify(definition) });
      if (result.status !== 200) throw new Error(errorMessage(result.status));
      openEditor(definition, result.data.code);
      status.textContent = '✓ Το αντίγραφο αποθηκεύτηκε ως προσχέδιο.';
      status.scrollIntoView({ block: 'center' });
    } catch (error) {
      status.textContent = error.message;
    } finally {
      setLibraryBusy(false);
    }
  }));
  if (!saved.published) {
    actions.append(control('Επεξεργασία', () => openEditor(saved.definition, saved.code)));
  }
  actions.append(control('Διαγραφή', async () => {
    if (!confirm('Να διαγραφεί η αποστολή και η πρόοδός της;')) return;
    setLibraryBusy(true);
    try {
      const result = await request('/api/builder', { action: 'delete', code: saved.code });
      if (result.status !== 200) throw new Error(errorMessage(result.status));
      await loadLibrary();
    } catch (error) {
      status.textContent = error.message;
    } finally {
      setLibraryBusy(false);
    }
  }, 'secondary-button danger-button'));
  actions.append(control(saved.published ? 'Παίξε' : 'Δοκιμή', () => startGame(saved.code, 'solo'), 'return-button'));
  card.append(label, actions);
  return card;
}

function blankPuzzle(type) {
  const findings = { code: 'Ο κωδικός βρέθηκε.', sequence: 'Η σειρά επιβεβαιώθηκε.', match: 'Τα στοιχεία αντιστοιχίστηκαν.',
    morse: 'Το σήμα αποκωδικοποιήθηκε.', lock: 'Η κλειδαριά άνοιξε.', documents: 'Τα έγγραφα ταυτοποιήθηκαν.' };
  const base = { type, title: types[type], clue: 'Γράψε εδώ τα στοιχεία του γρίφου.',
    finding: findings[type], options: [], targets: [], answer: '',
    split: false, partnerClue: '', documents: [] };
  if (type === 'code') return { ...base, title: 'Κωδικός', answer: '1234' };
  if (type === 'lock') return { ...base, clue: 'Στο σημείωμα αναγράφεται ο αριθμός 0518.', answer: '0518' };
  if (type === 'morse') return { ...base, clue: 'Αποκωδικοποίησε τους παλμούς.', answer: '729', split: true,
    partnerClue: 'Χρησιμοποίησε τον πίνακα Μορς για να βοηθήσεις τον συμπαίκτη σου.' };
  if (type === 'documents') return { ...base, clue: 'Βρες την εγγραφή που ταιριάζει στο αρχικό έγγραφο.',
    split: true, partnerClue: 'Διάβασε τα πεδία του αρχικού εγγράφου στον συμπαίκτη σου.',
    options: ['Ημερομηνία', 'Αριθμός φακέλου', 'Σφραγίδα'], documents: [
      { title: 'Αρχικό έγγραφο', fields: ['12/04/1982', 'Α-27', 'Κόκκινη'] },
      { title: 'Εγγραφή Α', fields: ['12/04/1982', 'Β-14', 'Μπλε'] },
      { title: 'Εγγραφή Β', fields: ['12/04/1982', 'Α-27', 'Κόκκινη'] },
      { title: 'Εγγραφή Γ', fields: ['17/05/1982', 'Α-27', 'Μπλε'] }
    ] };
  const options = ['Πρώτο', 'Δεύτερο', 'Τρίτο'];
  return { ...base, options, answer: '1,2,3',
    targets: type === 'match' ? ['Ένα', 'Δύο', 'Τρία'] : [] };
}

function openEditor(definition, code = '') {
  draft = structuredClone(definition);
  draftCode = code;
  show('editor');
  const image = $('#builder-editor-image');
  image.hidden = !art[draft.theme];
  if (!image.hidden) image.src = art[draft.theme];
  for (const key of ['title', 'description', 'ending']) {
    $('#builder-form').elements[key].value = draft[key];
  }
  const exact = Boolean(draft.lighthouse || draft.alps);
  $('#builder-description-field').hidden = exact;
  $('#builder-ending-field').hidden = exact;
  $('#builder-generic').hidden = exact;
  $('#builder-native').hidden = !exact;
  $('#builder-test').textContent = draft.lighthouse ? 'Δοκιμή με την ομάδα' : 'Δοκιμή';
  if (exact) {
    $('#builder-puzzles').replaceChildren();
    renderTemplateFields();
  } else {
    $('#builder-native').replaceChildren();
    renderPuzzles();
  }
}

function field(label, value, onInput, multiline = false, max = 80) {
  const wrapper = element('label', label);
  const input = element(multiline ? 'textarea' : 'input');
  input.value = value;
  input.maxLength = max;
  input.required = true;
  if (multiline) input.rows = 3;
  input.addEventListener('input', () => onInput(input.value));
  wrapper.append(input);
  return wrapper;
}

function formatField(wrapper, pattern, message, inputMode = 'text', alwaysShow = true) {
  const input = wrapper.querySelector('input');
  const maxLength = input.maxLength;
  input.removeAttribute('maxlength');
  input.pattern = pattern;
  input.inputMode = inputMode;
  const hint = element('small', message, 'builder-format-hint');
  hint.id = 'builder-format-' + ++formatHintId;
  hint.hidden = !alwaysShow;
  input.setAttribute('aria-label', wrapper.firstChild.textContent.trim());
  input.setAttribute('aria-describedby', hint.id);
  wrapper.append(hint);

  function update(showError) {
    input.setCustomValidity('');
    const tooLong = maxLength >= 0 && input.value.length > maxLength;
    const invalid = !input.validity.valid || tooLong;
    const error = input.validity.valueMissing ? 'Συμπλήρωσε το πεδίο. ' + message
      : tooLong ? 'Μέχρι ' + maxLength + ' χαρακτήρες. ' + message : message;
    if (invalid) input.setCustomValidity(error);
    if (showError && invalid) {
      input.setAttribute('aria-invalid', 'true');
      hint.textContent = error;
    } else {
      input.removeAttribute('aria-invalid');
      hint.textContent = message;
    }
    hint.hidden = !alwaysShow && !(showError && invalid);
    hint.classList.toggle('invalid', showError && invalid);
  }
  input.addEventListener('invalid', () => update(true));
  input.addEventListener('blur', () => update(true));
  input.addEventListener('input', () => update(input.hasAttribute('aria-invalid')));
  update(false);
}

const mechanisms = {
  'open-valve': 'Βαλβίδα', 'prime-pump': 'Αντλία', 'start-generator': 'Γεννήτρια',
  'vent-line': 'Εξαέρωση', 'drain-tank': 'Δεξαμενή', 'close-breaker': 'Διακόπτης'
};

function templatePanel(title, ...fields) {
  const panel = element('section', null, 'builder-panel');
  panel.append(element('h2', title), ...fields);
  return panel;
}

function renderTemplateFields() {
  const host = $('#builder-native');
  if (draft.lighthouse) {
    const settings = draft.lighthouse;
    const signal = field('Τριψήφιος κωδικός Morse (κενό για τυχαίο)', settings.signal,
      value => { settings.signal = value; }, false, 3);
    const signalInput = signal.querySelector('input');
    signalInput.required = false;
    formatField(signal, '[0-9]{3}', 'Τρία διαφορετικά ψηφία, π.χ. 729. Κενό για τυχαίο κωδικό.', 'numeric');
    const power = field('Τροφοδοσία (V)', settings.power, value => { settings.power = value; }, false, 4);
    formatField(power, '[1-9][0-9]{0,3}', 'Ακέραιος από 1 έως 9999, χωρίς το V, π.χ. 240.', 'numeric');
    const actions = Object.keys(mechanisms);
    const sequence = orderControls(Object.values(mechanisms),
      settings.sequence.map(action => actions.indexOf(action) + 1),
      value => { settings.sequence = value ? value.split(',').map(index => actions[Number(index) - 1]) : []; }, 4);
    const compass = element('div', null, 'builder-compass');
    ['Β', 'ΒΑ', 'Α', 'ΝΑ', 'Ν', 'ΝΔ', 'Δ', 'ΒΔ'].forEach((direction, index) => {
      const label = element('label', direction);
      const select = element('select');
      for (let position = 1; position <= 8; position++) select.add(new Option(String(position), String(position)));
      select.value = settings.positions[index];
      select.addEventListener('change', () => { settings.positions[index] = Number(select.value); });
      label.append(select);
      compass.append(label);
    });
    host.replaceChildren(
      templatePanel('Ασύρματος', signal),
      templatePanel('Μηχανοστάσιο', power, element('p', 'Επίλεξε τέσσερις μηχανισμούς με τη σειρά.'), sequence),
      templatePanel('Φυλάκιο', element('p', 'Αντιστοίχισε κάθε κατεύθυνση ανέμου σε μία θέση φάρου.'), compass));
  } else {
    const settings = draft.alps;
    const names = element('div', null, 'builder-compass builder-names');
    ['Bruce', 'Clara', 'Greta', 'Oliver', 'Vincent', 'Simon', 'Ταυτότητα θύματος',
      'Πραγματική ταυτότητα', 'Vera'].forEach((role, index) => {
      const name = field(role, settings.names[index], value => { settings.names[index] = value; }, false, 40);
      formatField(name, '[\\p{L}\\-]+ [\\p{L}\\-]+', 'Όνομα και επώνυμο με ένα κενό, π.χ. Anna Adler.', 'text', false);
      names.append(name);
    });
    const year = field('Έτος γέννησης / κωδικός βαλίτσας', settings.year,
      value => { settings.year = value; }, false, 4);
    formatField(year, '(19|20)[0-9]{2}', 'Τετραψήφιο έτος από 1900 έως 2099, π.χ. 1971.', 'numeric');
    const bagTag = field('Ετικέτα αποσκευής', settings.bagTag,
      value => { settings.bagTag = value.toUpperCase(); }, false, 4);
    bagTag.querySelector('input').addEventListener('input', event => {
      event.currentTarget.value = event.currentTarget.value.toUpperCase();
    });
    formatField(bagTag, '[A-Z]-[0-9]{2}', 'Ένα λατινικό γράμμα, παύλα και δύο ψηφία, π.χ. A-17.');
    host.replaceChildren(
      templatePanel('Πρόσωπα', element('p', 'Γράψε όνομα και επώνυμο με ένα κενό. Κάθε πρόσωπο χρειάζεται διαφορετικό μικρό όνομα.'), names),
      templatePanel('Βιβλιάρια και βαλίτσα', year, bagTag,
        field('Υγεία και φάρμακο του επιβάτη', settings.medical, value => { settings.medical = value; }),
        field('Υγεία και φάρμακο λανθασμένης εγγραφής', settings.otherMedical,
          value => { settings.otherMedical = value; })));
  }
}

function renderPuzzles() {
  $('#builder-count').textContent = draft.puzzles.length + ' / 4';
  $('#builder-add').querySelectorAll('button').forEach(button => { button.disabled = draft.puzzles.length >= 4; });
  $('#builder-puzzles').replaceChildren(...draft.puzzles.map(puzzleEditor));
}

function movePuzzle(from, to) {
  if (from === to || to < 0 || to >= draft.puzzles.length) return;
  const [puzzle] = draft.puzzles.splice(from, 1);
  draft.puzzles.splice(to, 0, puzzle);
  renderPuzzles();
  const moved = $('#builder-puzzles').children[to];
  moved.querySelector('h3').focus({ preventScroll: true });
  moved.scrollIntoView({ block: 'nearest' });
}

function puzzleEditor(puzzle, index) {
  const card = element('article', null, 'builder-puzzle-editor');
  const header = element('div', null, 'builder-heading');
  const actions = element('div', null, 'builder-card-actions');
  actions.append(control('Δοκιμή γρίφου', () => previewPuzzle(puzzle, card), 'return-button'),
    control('Αφαίρεση', () => {
      draft.puzzles.splice(index, 1);
      renderPuzzles();
    }));
  const title = element('div', null, 'builder-puzzle-title');
  const handle = element('span', '⠿', 'builder-drag-handle');
  handle.title = 'Σύρε για αλλαγή σειράς';
  handle.setAttribute('aria-hidden', 'true');
  let target = null;
  handle.addEventListener('pointerdown', event => {
    if (event.button !== 0) return;
    event.preventDefault();
    handle.setPointerCapture(event.pointerId);
    card.classList.add('dragging');
  });
  handle.addEventListener('pointermove', event => {
    if (!handle.hasPointerCapture(event.pointerId)) return;
    target?.classList.remove('drop-target');
    target = document.elementFromPoint(event.clientX, event.clientY)?.closest('.builder-puzzle-editor');
    if (target !== card) target?.classList.add('drop-target');
  });
  function finishDrag(event) {
    if (!handle.hasPointerCapture(event.pointerId)) return;
    handle.releasePointerCapture(event.pointerId);
    card.classList.remove('dragging');
    target?.classList.remove('drop-target');
    const to = Array.from($('#builder-puzzles').children).indexOf(target);
    target = null;
    if (event.type === 'pointerup') movePuzzle(index, to);
  }
  handle.addEventListener('pointerup', finishDrag);
  handle.addEventListener('pointercancel', finishDrag);
  const heading = element('h3', (index + 1) + '. ' + types[puzzle.type]);
  heading.tabIndex = -1;
  title.append(handle, heading);
  const movement = element('div', null, 'builder-move-actions');
  for (const [direction, offset, icon] of [['πάνω', -1, '↑'], ['κάτω', 1, '↓']]) {
    const button = control(icon, () => movePuzzle(index, index + offset));
    button.setAttribute('aria-label', 'Μετακίνησε τον γρίφο ' + (index + 1) + ' ' + direction);
    button.title = button.getAttribute('aria-label');
    button.disabled = index + offset < 0 || index + offset >= draft.puzzles.length;
    movement.append(button);
  }
  title.append(movement);
  header.append(title, actions);
  card.append(header,
    field('Τίτλος γρίφου', puzzle.title, value => { puzzle.title = value; }),
    field('Εύρημα μετά τη λύση', puzzle.finding, value => { puzzle.finding = value; }, false, 180),
    field('Στοιχεία για τον παίκτη που απαντά', puzzle.clue, value => { puzzle.clue = value; }, true, 600),
    cooperationEditor(puzzle));

  if (['code', 'lock', 'morse'].includes(puzzle.type)) {
    const label = puzzle.type === 'lock' ? 'Τετραψήφιος κωδικός' : puzzle.type === 'morse'
      ? 'Ψηφία προς μετάδοση (3–6)' : 'Σωστός κωδικός ή απάντηση';
    const answer = field(label, puzzle.answer, value => { puzzle.answer = value; }, false,
      puzzle.type === 'lock' ? 4 : puzzle.type === 'morse' ? 6 : 80);
    if (puzzle.type === 'lock') {
      formatField(answer, '[0-9]{4}', 'Ακριβώς τέσσερα ψηφία, π.χ. 0518.', 'numeric');
    } else if (puzzle.type === 'morse') {
      formatField(answer, '[0-9]{3,6}', 'Από 3 έως 6 ψηφία, π.χ. 729.', 'numeric');
    }
    card.append(answer);
    return card;
  }
  if (puzzle.type === 'documents') {
    card.append(documentEditor(puzzle));
    return card;
  }
  const solution = element('div', null, 'builder-solution');
  const options = element('div', null, 'builder-option-fields');
  const optionField = (key, label) => {
    const wrapper = field(label, puzzle[key].join('\n'), value => {
      const next = value.split('\n').map(item => item.trim()).filter(Boolean);
      if (next.length !== puzzle[key].length) puzzle.answer = '';
      puzzle[key] = next;
    }, true, 500);
    wrapper.querySelector('textarea').addEventListener('change', () => renderSolution(puzzle, solution));
    return wrapper;
  };
  options.append(optionField('options', puzzle.type === 'match' ? 'Αριστερά στοιχεία (ένα ανά γραμμή)' : 'Επιλογές (μία ανά γραμμή)'));
  if (puzzle.type === 'match') options.append(optionField('targets', 'Δεξιά στοιχεία (ένα ανά γραμμή)'));
  card.append(options, solution);
  renderSolution(puzzle, solution);
  return card;
}

function cooperationEditor(puzzle) {
  const panel = element('div', null, 'builder-cooperation');
  const toggle = element('label', null, 'builder-split-toggle');
  const checkbox = element('input');
  checkbox.type = 'checkbox';
  checkbox.checked = Boolean(puzzle.split);
  toggle.append(checkbox, 'Συνεργατικός γρίφος');
  const detail = element('div', null, 'builder-cooperation-detail');
  const clue = field('Στοιχείο συνεργάτη', puzzle.partnerClue ?? '', value => { puzzle.partnerClue = value; }, true, 600);
  const input = clue.querySelector('textarea');
  const automatic = ['morse', 'documents'].includes(puzzle.type);
  const description = { morse: 'Ο συνεργάτης βλέπει τον πίνακα Μορς.', documents: 'Ο συνεργάτης βλέπει το αρχικό έγγραφο.' };
  detail.append(element('p', description[puzzle.type] ?? 'Δώσε στους δύο παίκτες διαφορετικά στοιχεία για την ίδια λύση.'), clue);
  function update() {
    puzzle.split = checkbox.checked;
    detail.hidden = !puzzle.split;
    input.disabled = !puzzle.split;
    input.required = !automatic && puzzle.split;
  }
  checkbox.addEventListener('change', update);
  update();
  panel.append(toggle, detail);
  return panel;
}

function documentEditor(puzzle) {
  const panel = element('div', null, 'builder-document-editor');
  panel.append(element('p', 'Μία μόνο εγγραφή πρέπει να ταιριάζει και στα τρία πεδία του αρχικού εγγράφου.'));
  const fields = element('div', null, 'builder-document-labels');
  puzzle.options.forEach((value, i) => fields.append(field('Όνομα πεδίου ' + (i + 1), value, next => {
    puzzle.options[i] = next;
  })));
  panel.append(fields);
  const cards = element('div', null, 'builder-document-grid');
  puzzle.documents.forEach((document, i) => {
    const card = element('section', null, 'builder-document');
    card.append(element('h4', i === 0 ? 'Αρχικό έγγραφο' : 'Υποψήφια εγγραφή ' + i),
      field('Τίτλος εγγράφου', document.title, value => { document.title = value; }));
    document.fields.forEach((value, j) => card.append(field('Πεδίο ' + (j + 1), value, next => {
      document.fields[j] = next;
    })));
    cards.append(card);
  });
  panel.append(cards);
  return panel;
}

function puzzleError(puzzle) {
  if (!puzzle.title.trim() || !puzzle.finding.trim() || !puzzle.clue.trim()) {
    return 'Συμπλήρωσε τον τίτλο, τα στοιχεία και το εύρημα του γρίφου.';
  }
  if (puzzle.split && !['morse', 'documents'].includes(puzzle.type) && !puzzle.partnerClue.trim()) {
    return 'Γράψε το στοιχείο που θα βλέπει ο συνεργάτης.';
  }
  if (puzzle.type === 'code' && !puzzle.answer.trim()) return 'Γράψε τη σωστή απάντηση.';
  if (puzzle.type === 'sequence' || puzzle.type === 'match') {
    const max = puzzle.type === 'sequence' ? 6 : 4;
    const lists = puzzle.type === 'sequence' ? [puzzle.options] : [puzzle.options, puzzle.targets];
    if (lists.some(values => values.length < 2 || values.length > max)) {
      return 'Γράψε 2–' + max + ' επιλογές, μία ανά γραμμή.';
    }
    if (lists.some(values => values.some(value => value.length > 80))) {
      return 'Κάθε επιλογή μπορεί να έχει έως 80 χαρακτήρες.';
    }
    if (lists.some(values => new Set(values).size !== values.length)) {
      return 'Κάθε επιλογή πρέπει να είναι διαφορετική από τις υπόλοιπες της ίδιας λίστας.';
    }
  }
  if (puzzle.type === 'documents') {
    if (puzzle.options.some(label => !label.trim()) || puzzle.documents.some(document =>
      !document.title.trim() || document.fields.some(value => !value.trim()))) {
      return 'Συμπλήρωσε τους τίτλους των εγγράφων, τα ονόματα και τις τιμές των πεδίων.';
    }
    const reference = JSON.stringify(puzzle.documents[0].fields);
    if (puzzle.documents.slice(1).filter(doc => JSON.stringify(doc.fields) === reference).length !== 1) {
      return 'Χρειάζεται ακριβώς μία εγγραφή που να ταιριάζει στο αρχικό έγγραφο.';
    }
    if (new Set(puzzle.documents.map(doc => doc.title)).size !== puzzle.documents.length
        || new Set(puzzle.options).size !== puzzle.options.length) {
      return 'Χρησιμοποίησε διαφορετικούς τίτλους εγγράφων και ονόματα πεδίων.';
    }
  }
  if (puzzle.type === 'sequence' && puzzle.answer.split(',').filter(Boolean).length < 2) {
    return 'Επίλεξε τουλάχιστον δύο ενέργειες στη σωστή σειρά.';
  }
  if (puzzle.type === 'match' && (puzzle.options.length !== puzzle.targets.length
      || puzzle.answer.split(',').length !== puzzle.options.length || puzzle.answer.split(',').includes('0')
      || new Set(puzzle.answer.split(',')).size !== puzzle.options.length || !puzzle.answer)) {
    return 'Συμπλήρωσε μία διαφορετική αντιστοίχιση για κάθε στοιχείο.';
  }
  return '';
}

function orderControls(options, current, onChange, limit) {
  const wrapper = element('div', null, 'builder-order');
  const buttons = element('div', null, 'builder-order-buttons');
  const preview = element('p', null, 'builder-order-value');
  let chosen = [...current];
  function update() {
    preview.textContent = chosen.length ? chosen.map(index => options[index - 1]).join(' → ') : 'Επίλεξε τη σειρά';
    Array.from(buttons.children).forEach((button, index) => {
      button.disabled = chosen.includes(index + 1) || chosen.length >= limit;
      button.setAttribute('aria-pressed', String(chosen.includes(index + 1)));
    });
    onChange(chosen.join(','));
  }
  buttons.append(...options.map((name, index) => control(name, () => {
    chosen.push(index + 1);
    update();
  })));
  wrapper.append(buttons, preview, control('Καθαρισμός', () => {
    chosen = [];
    update();
  }));
  update();
  return wrapper;
}

function matchControls(options, targets, current, onChange) {
  const wrapper = element('div', null, 'builder-match');
  const values = options.map((_, index) => current[index] || 0);
  options.forEach((name, index) => {
    const label = element('label', name);
    const select = element('select');
    select.append(new Option('Επιλογή', '0'), ...targets.map((target, i) => new Option(target, String(i + 1))));
    select.value = String(values[index]);
    select.addEventListener('change', () => {
      values[index] = Number(select.value);
      onChange(values.join(','));
    });
    label.append(select);
    wrapper.append(label);
  });
  return wrapper;
}

function renderSolution(puzzle, host) {
  const current = puzzle.answer.split(',').filter(Boolean).map(Number);
  host.replaceChildren(element('h4', 'Σωστή λύση'));
  if (puzzle.type === 'sequence') {
    host.append(orderControls(puzzle.options, current, value => { puzzle.answer = value; }, puzzle.options.length));
  } else {
    host.append(matchControls(puzzle.options, puzzle.targets, current, value => { puzzle.answer = value; }));
  }
}

function editorError(message) {
  status.textContent = message;
  status.scrollIntoView({ block: 'center' });
  return false;
}

function templateError() {
  if (draft.lighthouse) {
    const { signal, sequence, positions } = draft.lighthouse;
    if (signal && new Set(signal).size !== 3) return 'Ασύρματος: βάλε τρία διαφορετικά ψηφία, π.χ. 729.';
    if (sequence.length !== 4) return 'Μηχανοστάσιο: επίλεξε τέσσερις διαφορετικούς μηχανισμούς με τη σειρά.';
    if (new Set(positions).size !== 8) return 'Φυλάκιο: χρησιμοποίησε κάθε θέση από 1 έως 8 μόνο μία φορά.';
  }
  if (draft.alps) {
    const { names, medical, otherMedical } = draft.alps;
    if (new Set(names.map(name => name.split(' ')[0].toLowerCase())).size !== names.length) {
      return 'Πρόσωπα: κάθε χαρακτήρας χρειάζεται διαφορετικό μικρό όνομα.';
    }
    if (!medical.trim() || !otherMedical.trim()) return 'Βιβλιάρια: συμπλήρωσε τα στοιχεία υγείας και των δύο εγγραφών.';
    if (medical.trim().toLowerCase() === otherMedical.trim().toLowerCase()) {
      return 'Βιβλιάρια: τα στοιχεία υγείας της λανθασμένης εγγραφής πρέπει να διαφέρουν.';
    }
  }
  return '';
}

function confirmPublication() {
  const dialog = $('#builder-publish-review');
  $('#builder-publish-name').textContent = draft.title;
  const exact = draft.lighthouse || draft.alps;
  $('#builder-publish-detail').textContent = exact
    ? (draft.lighthouse ? 'Πλήρες πρότυπο Φάρου · 2 παίκτες' : 'Πλήρες πρότυπο Άλπεων · 1–4 παίκτες')
    : draft.puzzles.length + ' γρίφοι · 1–4 παίκτες';
  const list = $('#builder-publish-puzzles');
  list.hidden = Boolean(exact);
  list.replaceChildren(...draft.puzzles.map(puzzle => {
    const row = element('li');
    row.append(element('span', puzzle.title));
    const detail = [puzzle.title === types[puzzle.type] ? '' : types[puzzle.type],
      puzzle.split ? 'Συνεργατικός' : ''].filter(Boolean).join(' · ');
    if (detail) row.append(element('small', detail, 'builder-muted'));
    return row;
  }));
  dialog.returnValue = '';
  dialog.showModal();
  return new Promise(resolve => {
    dialog.addEventListener('close', () => resolve(dialog.returnValue === 'publish'), { once: true });
  });
}

async function saveDraft(action) {
  status.textContent = '';
  if (!$('#builder-form').reportValidity()) return false;
  if (!draft.lighthouse && !draft.alps && (draft.puzzles.length < 2 || draft.puzzles.length > 4)) {
    return editorError('Χρειάζονται 2–4 γρίφοι.');
  }
  const invalidTemplate = templateError();
  if (invalidTemplate) return editorError(invalidTemplate);
  for (const puzzle of draft.puzzles) {
    const error = puzzleError(puzzle);
    if (error) return editorError(puzzle.title + ': ' + error);
  }
  for (const key of ['title', 'description', 'ending']) draft[key] = $('#builder-form').elements[key].value.trim();
  if (!draft.title || !draft.description || !draft.ending) return editorError('Συμπλήρωσε τα στοιχεία της αποστολής.');
  if (action === 'publish' && !await confirmPublication()) return false;
  $('#builder-form').inert = true;
  const result = await request('/api/builder', {
    action: draftCode ? 'save' : 'create', ...(draftCode && { code: draftCode }), definition: JSON.stringify(draft)
  });
  if (result.status !== 200) throw new Error(errorMessage(result.status));
  draftCode = result.data.code;
  status.textContent = 'Το προσχέδιο αποθηκεύτηκε.';
  return true;
}

async function editorAction(action) {
  if (submitting) return;
  submitting = true;
  $('#builder-home').disabled = true;
  try {
    if (!await saveDraft(action)) return;
    if (action === 'test') {
      await startGame(draftCode, 'solo');
    } else if (action === 'publish') {
      const result = await request('/api/builder', { action: 'publish', code: draftCode });
      if (result.status !== 200) throw new Error(errorMessage(result.status));
      await loadLibrary('✓ Η αποστολή δημοσιεύτηκε. Κωδικός: ' + draftCode);
    } else {
      await loadLibrary('✓ Η αποστολή αποθηκεύτηκε επιτυχώς.');
    }
  } catch (error) {
    status.textContent = error.message;
  } finally {
    submitting = false;
    $('#builder-home').disabled = false;
    $('#builder-form').inert = false;
  }
}

async function startGame(code, chosenMode) {
  if (gameRequest) return;
  gameRequest = true;
  setLibraryBusy(true);
  try {
    const result = await request('/api/custom-mission', { action: 'start', code, mode: chosenMode });
    if (result.status !== 200) throw new Error(errorMessage(result.status));
    if (result.data.url) {
      location.assign(result.data.url);
      return;
    }
    mode = chosenMode;
    active = -1;
    game = undefined;
    show('game');
    $('#builder-challenge').hidden = true;
    applyGame(result.data);
    $('#builder-game-title').focus({ preventScroll: true });
  } catch (error) {
    status.textContent = error.message;
  } finally {
    gameRequest = false;
    setLibraryBusy(false);
  }
}

function applyGame(next) {
  const previous = game;
  const changed = !game || JSON.stringify(game.puzzles) !== JSON.stringify(next.puzzles)
    || JSON.stringify(game.solved) !== JSON.stringify(next.solved) || game.durationSeconds !== next.durationSeconds;
  game = next;
  if (!changed) return;
  $('#builder-scene').className = 'builder-scene theme-' + game.theme;
  $('#builder-game-title').textContent = game.title;
  $('#builder-game-description').textContent = game.description;
  $('#builder-game-count').textContent = game.solved.length + ' / ' + game.puzzles.length;
  $('#builder-progress').max = game.puzzles.length;
  $('#builder-progress').value = game.solved.length;
  $('#builder-game-puzzles').replaceChildren(...game.puzzles.map((puzzle, index) => {
    const button = control(puzzle.title, () => openPuzzle(index), 'builder-game-card');
    const responsibility = { all: '', solve: ' · Λύνεις', clue: ' · Έχεις στοιχείο', observe: ' · Συμπαίκτες' };
    const category = puzzle.title === types[puzzle.type] ? '' : types[puzzle.type];
    const detail = [category, responsibility[puzzle.role].replace(/^ · /, '')].filter(Boolean).join(' · ');
    if (game.solved.includes(index)) button.append(element('small', '✓ Ολοκληρώθηκε'));
    else if (detail) button.append(element('small', detail));
    button.classList.toggle('solved', game.solved.includes(index));
    button.disabled = game.solved.includes(index);
    return button;
  }));
  const findings = game.puzzles.filter(puzzle => puzzle.finding);
  $('#builder-journal-empty').hidden = findings.length > 0;
  $('#builder-findings').replaceChildren(...findings.map(puzzle => element('li', puzzle.finding)));
  if (active >= 0 && game.solved.includes(active)) {
    active = -1;
    $('#builder-challenge').hidden = true;
  } else if (active >= 0 && JSON.stringify(previous?.puzzles[active]) !== JSON.stringify(game.puzzles[active])) {
    openPuzzle(active);
  }
  const complete = game.durationSeconds != null;
  $('#builder-finished').hidden = !complete;
  if (complete) {
    $('#builder-game-puzzles').hidden = true;
    $('#builder-challenge').hidden = true;
    $('#builder-ending').textContent = game.ending;
    const seconds = game.durationSeconds;
    $('#builder-time').textContent = 'Χρόνος ολοκλήρωσης: ' + Math.floor(seconds / 60) + '′ ' + seconds % 60 + '″';
    $('#builder-finished').scrollIntoView({ block: 'nearest' });
  } else {
    $('#builder-game-puzzles').hidden = false;
  }
}

function canSubmit(puzzle) {
  return puzzle.role === 'all' || puzzle.role === 'solve';
}

function lockControls(onChange) {
  const lock = element('div', null, 'builder-lock');
  const values = ['0', '0', '0', '0'];
  values.forEach((value, index) => {
    const wheel = element('div', null, 'builder-wheel');
    const input = element('input');
    input.value = value;
    input.inputMode = 'numeric';
    input.maxLength = 1;
    input.setAttribute('aria-label', 'Ψηφίο ' + (index + 1));
    input.pattern = '[0-9]';
    function update(next) {
      values[index] = next;
      input.value = next;
      onChange(values.join(''));
    }
    function rotate(delta) {
      update(String((Number(values[index]) + delta + 10) % 10));
    }
    input.addEventListener('input', () => update(input.value.replace(/[^0-9]/g, '').slice(-1)));
    input.addEventListener('keydown', event => {
      if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
        event.preventDefault();
        rotate(event.key === 'ArrowUp' ? 1 : -1);
      }
    });
    for (const [label, delta] of [['Αύξηση', 1], ['Μείωση', -1]]) {
      const button = control(delta > 0 ? '▴' : '▾', () => rotate(delta));
      button.setAttribute('aria-label', label + ' ψηφίου ' + (index + 1));
      wheel.append(button);
      if (delta > 0) wheel.append(input);
    }
    lock.append(wheel);
  });
  onChange(values.join(''));
  return lock;
}

function documentCard(document, labels, choose) {
  const card = element('article', null, 'builder-document');
  card.append(element('h4', document.title));
  document.fields.forEach((value, i) => {
    const content = element('span', null, 'builder-document-field');
    content.append(element('small', labels[i]), element('span', value));
    if (choose) {
      const button = control(null, () => choose(card, button, i));
      button.setAttribute('aria-pressed', 'false');
      button.append(content);
      card.append(button);
    } else {
      card.append(content);
    }
  });
  return card;
}

function documentControls(puzzle, onChange) {
  const grid = element('div', null, 'builder-document-grid');
  let selected = -1;
  const fields = new Set();
  puzzle.documents.forEach((document, index) => {
    const card = documentCard(document, puzzle.options, (activeCard, button, fieldIndex) => {
      if (selected !== index) {
        grid.querySelectorAll('button').forEach(button => button.setAttribute('aria-pressed', 'false'));
        grid.querySelectorAll('article').forEach(record => record.classList.remove('selected'));
        fields.clear();
        selected = index;
      }
      activeCard.classList.add('selected');
      if (fields.has(fieldIndex)) fields.delete(fieldIndex);
      else fields.add(fieldIndex);
      button.setAttribute('aria-pressed', String(fields.has(fieldIndex)));
      onChange(fields.size === 3 ? (index + 1) + ':1,2,3' : '');
    });
    grid.append(card);
  });
  return grid;
}

function renderPuzzle(puzzle, clues, host) {
  clues.replaceChildren();
  host.replaceChildren();
  if (puzzle.role !== 'all') {
    const role = puzzle.role === 'solve' ? 'Εσύ υποβάλλεις τη λύση.' : puzzle.role === 'clue'
      ? 'Εσύ έχεις το στοιχείο του συνεργάτη.' : 'Οι συμπαίκτες σου εξετάζουν αυτόν τον γρίφο.';
    clues.append(element('p', role, 'builder-role'),
      element('p', 'Απαντά: ' + puzzle.solver + ' · Βοηθά: ' + puzzle.partner, 'builder-muted'));
  }
  if (puzzle.clue) clues.append(element('p', puzzle.clue));
  if (puzzle.partnerClue) clues.append(element('p', puzzle.partnerClue, 'builder-partner-clue'));
  if (puzzle.signal) clues.append(element('p', puzzle.signal, 'builder-morse-signal'));
  if (puzzle.morseKey.length) {
    const key = element('dl', null, 'builder-morse-key');
    puzzle.morseKey.forEach((code, index) => {
      const pair = element('div');
      pair.append(element('dt', String(index)), element('dd', code));
      key.append(pair);
    });
    clues.append(key);
  }
  if (puzzle.reference) {
    const reference = documentCard(puzzle.reference, puzzle.options);
    reference.classList.add('builder-reference');
    if (puzzle.reference.title !== 'Αρχικό έγγραφο') {
      reference.querySelector('h4').textContent = 'Αρχικό έγγραφο · ' + puzzle.reference.title;
    }
    clues.append(reference);
  }
  if (!canSubmit(puzzle)) return;
  if (puzzle.type === 'code' || puzzle.type === 'morse') {
    const input = field('Απάντηση', '', () => {}, false, puzzle.type === 'morse' ? 6 : 80);
    const answer = input.querySelector('input');
    answer.name = 'answer';
    if (puzzle.type === 'morse') {
      formatField(input, '[0-9]{3,6}', 'Γράψε έναν αριθμό με 3 έως 6 ψηφία.', 'numeric');
    }
    host.append(input);
    return;
  }
  const answer = element('input');
  answer.type = 'hidden';
  answer.name = 'answer';
  const update = value => { answer.value = value; };
  host.append(answer);
  if (puzzle.type === 'lock') host.append(lockControls(update));
  if (puzzle.type === 'documents') {
    host.append(element('p', 'Επίλεξε τα τρία πεδία που ταιριάζουν σε μία εγγραφή.'), documentControls(puzzle, update));
  }
  if (puzzle.type === 'sequence') host.append(orderControls(puzzle.options, [], update, puzzle.count));
  if (puzzle.type === 'match') host.append(matchControls(puzzle.options, puzzle.targets, [], update));
}

function submittedAnswer(form, puzzle, feedback) {
  const answer = new FormData(form).get('answer') || '';
  if (!answer || (puzzle.type === 'match' && answer.split(',').includes('0'))
      || (puzzle.type === 'lock' && !/^[0-9]{4}$/.test(answer))) {
    feedback.textContent = 'Συμπλήρωσε την απάντηση.';
    return null;
  }
  return answer;
}

async function previewPuzzle(puzzle, card) {
  if (previewLoading || !Array.from(card.querySelectorAll('input,textarea,select')).every(field => field.reportValidity())) return;
  const error = puzzleError(puzzle);
  if (error) {
    status.textContent = error;
    status.scrollIntoView({ block: 'center' });
    return;
  }
  previewLoading = true;
  try {
    const definition = structuredClone(puzzle);
    const result = await request('/api/builder', { action: 'preview', puzzle: JSON.stringify(definition) });
    if (!card.isConnected || $('#builder-editor').hidden || submitting) return;
    if (result.status !== 200) throw new Error(errorMessage(result.status));
    previewDefinition = definition;
    $('#builder-preview-title').textContent = result.data.puzzle.title;
    $('#builder-preview-feedback').textContent = '';
    renderPuzzle(result.data.puzzle, $('#builder-preview-clues'), $('#builder-preview-answer'));
    $('#builder-preview').classList.toggle('document-preview', puzzle.type === 'documents');
    $('#builder-preview').showModal();
    $('#builder-preview').scrollTop = 0;
  } catch (failure) {
    if (!card.isConnected || $('#builder-editor').hidden || submitting) return;
    status.textContent = failure.message;
    status.scrollIntoView({ block: 'center' });
  } finally {
    previewLoading = false;
  }
}

function openPuzzle(index) {
  if (game.solved.includes(index)) return;
  active = index;
  const puzzle = game.puzzles[index];
  $('#builder-challenge-title').textContent = puzzle.title;
  $('#builder-answer-status').textContent = '';
  renderPuzzle(puzzle, $('#builder-clue'), $('#builder-answer'));
  $('#builder-answer-form').hidden = !canSubmit(puzzle);
  $('#builder-challenge').hidden = false;
  $('#builder-answer').querySelector('input:not([type="hidden"]),button,select')?.focus();
}

async function playRequest(action, fields = {}) {
  if (!game) return;
  if (gameRequest) {
    if (action === 'submit') pendingSubmission = fields;
    return;
  }
  gameRequest = true;
  try {
    const result = await request('/api/custom-mission', { action, code: game.code, mode, ...fields });
    if ($('#builder-game').hidden) return;
    if ([200, 422, 429].includes(result.status) || (result.status === 403 && result.data.puzzles)) {
      status.textContent = '';
      applyGame(result.data);
      if (action === 'submit' && active === fields.puzzle) $('#builder-answer-status').textContent =
        result.status === 422 ? 'Δοκίμασε ξανά.' : result.status === 429 ? 'Περίμενε λίγο πριν δοκιμάσεις ξανά.'
          : result.status === 403 ? 'Η απάντηση υποβάλλεται από τον παίκτη που έχει αναλάβει τον γρίφο.' : '';
    } else {
      status.textContent = errorMessage(result.status);
      if (result.status === 404 || result.status === 403) {
        game = undefined;
        $('#builder-challenge').hidden = true;
        $('#builder-game-puzzles').hidden = true;
      }
    }
  } catch {
    status.textContent = 'Η σύνδεση διακόπηκε. Δοκίμασε ξανά.';
  } finally {
    gameRequest = false;
    const queued = pendingSubmission;
    pendingSubmission = undefined;
    if (queued && game && !$('#builder-game').hidden) void playRequest('submit', queued);
  }
}

document.querySelectorAll('[data-template]').forEach(button => button.addEventListener('click', () => {
  const theme = button.dataset.template;
  const definition = templates.find(item => item.theme === theme) ?? {
    theme: 'blank', title: '', description: '', ending: 'Η αποστολή ολοκληρώθηκε!',
    puzzles: [blankPuzzle('code'), blankPuzzle('sequence')]
  };
  openEditor(definition);
}));
document.querySelectorAll('[data-add]').forEach(button => button.addEventListener('click', () => {
  if (draft.puzzles.length >= 4) return;
  draft.puzzles.push(blankPuzzle(button.dataset.add));
  renderPuzzles();
  $('#builder-puzzles').lastElementChild.scrollIntoView({ block: 'start' });
}));
$('#builder-home').addEventListener('click', () => loadLibrary());
$('#builder-form').addEventListener('submit', event => { event.preventDefault(); void editorAction('save'); });
$('#builder-test').addEventListener('click', () => editorAction('test'));
$('#builder-publish').addEventListener('click', () => editorAction('publish'));
formatField($('#builder-join input[name="code"]').closest('label'), '[A-Fa-f0-9]{12}',
  '12 χαρακτήρες: ψηφία ή λατινικά γράμματα A–F, π.χ. 1A2B3C4D5E6F.');
$('#builder-join').addEventListener('submit', event => {
  event.preventDefault();
  const form = new FormData(event.currentTarget);
  void startGame(String(form.get('code')).trim().toUpperCase(), form.get('mode'));
});
$('#builder-answer-form').addEventListener('submit', event => {
  event.preventDefault();
  if (active < 0 || !game || !canSubmit(game.puzzles[active])) return;
  const answer = submittedAnswer(event.currentTarget, game.puzzles[active], $('#builder-answer-status'));
  if (answer !== null) void playRequest('submit', { puzzle: active, answer });
});
$('#builder-preview-close').addEventListener('click', () => $('#builder-preview').close());
$('#builder-preview').addEventListener('close', () => { previewDefinition = undefined; });
$('#builder-preview-form').addEventListener('submit', async event => {
  event.preventDefault();
  if (!previewDefinition) return;
  const definition = previewDefinition;
  const feedback = $('#builder-preview-feedback');
  const answer = submittedAnswer(event.currentTarget, definition, feedback);
  if (answer === null || previewLoading) return;
  previewLoading = true;
  $('#builder-preview-submit').disabled = true;
  try {
    const result = await request('/api/builder', { action: 'preview', puzzle: JSON.stringify(definition), answer });
    if (result.status !== 200) throw new Error(errorMessage(result.status));
    if (previewDefinition === definition) feedback.textContent = result.data.correct
      ? '✓ Σωστά! ' + result.data.puzzle.finding : 'Δοκίμασε ξανά.';
  } catch (error) {
    if (previewDefinition === definition) feedback.textContent = error.message;
  } finally {
    previewLoading = false;
    $('#builder-preview-submit').disabled = false;
  }
});
setInterval(() => {
  if (game && game.durationSeconds == null && !$('#builder-game').hidden && !document.hidden) {
    void playRequest('poll');
  }
}, 1100);
void loadLibrary();
