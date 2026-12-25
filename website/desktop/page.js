import { setupPalette } from './palette.js';

const views = [...document.querySelectorAll('.views a')];
const screenLink = document.querySelector('.screen');
const screenshot = screenLink.querySelector('img');
const caption = document.querySelector('figcaption');

function show(view) {
  for (const link of views) link.removeAttribute('aria-current');
  view.setAttribute('aria-current', 'true');
  screenLink.href = screenshot.src = view.href;
  screenshot.alt = view.dataset.alt;
  caption.textContent = view.dataset.caption;
}

views.forEach((view, index) => {
  view.addEventListener('click', event => {
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    show(view);
  });
  view.addEventListener('keydown', event => {
    if (event.altKey || event.ctrlKey || event.metaKey) return;
    const step = event.key === 'ArrowRight' ? 1 : event.key === 'ArrowLeft' ? -1 : 0;
    if (!step) return;
    event.preventDefault();
    const next = views[(index + step + views.length) % views.length];
    next.focus();
    show(next);
  });
});

if (navigator.clipboard?.writeText) {
  for (const command of document.querySelectorAll('.command')) {
    const code = command.querySelector('code');
    const copy = document.createElement('button');
    copy.textContent = 'Copy';
    copy.setAttribute('aria-live', 'polite');
    let timer;
    copy.addEventListener('click', async () => {
      clearTimeout(timer);
      try {
        await navigator.clipboard.writeText(code.textContent);
        copy.textContent = 'Copied';
      } catch {
        window.getSelection().selectAllChildren(code);
        copy.textContent = 'Selected';
      }
      timer = setTimeout(() => { copy.textContent = 'Copy'; }, 1800);
    });
    command.append(copy);
  }
}

setupPalette(index => {
  show(views[index]);
  views[index].focus({ preventScroll: true });
  document.querySelector('.showcase').scrollIntoView();
});
