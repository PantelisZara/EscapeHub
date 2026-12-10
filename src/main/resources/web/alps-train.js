const carriages = document.querySelectorAll('.train-carriages a');
const trainHint = document.querySelector('#train-hint');
function selectCarriage(carriage) {
  trainHint.hidden = true;
  for (const option of carriages) {
    const selected = option === carriage;
    option.setAttribute('aria-pressed', String(selected));
    document.getElementById(option.getAttribute('aria-controls')).hidden = !selected;
  }
}

for (const carriage of carriages) {
  carriage.addEventListener('click', event => {
    event.preventDefault();
    selectCarriage(carriage);
  });
  carriage.addEventListener('keydown', event => {
    if (event.key === ' ') event.preventDefault();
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
