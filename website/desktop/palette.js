import bindings from './keybindings.js';

const palette = document.querySelector('#palette');
const input = palette.querySelector('input');
const results = palette.querySelector('#results');
const hint = palette.querySelector('.action-hint');
const preview = document.querySelector('#preview');

const previews = new Map([
  ['Open thread', 'columns'],
  ['Posts', 'feed'],
  ['Photos', 'gallery'],
  ['Open gallery from grid', 'gallery'],
  ['Search profiles', 'profile-search'],
  ['Notifications', 'notification-actions'],
  ['Videos', 'live-video'],
  ['Articles', 'article-quotes'],
  ['Highlights', 'highlights'],
  ['Voice', 'voice-note'],
  ['Hashtags', 'hashtag'],
  ['Zap activity', 'zap-activity'],
  ['Open video, photos or first link', 'video'],
  ['Show or hide note details', 'note-details'],
  ['Translate note or selection offline', 'translation'],
  ['Feather tracker', 'issues'],
  ['Settings', 'settings'],
  ['Reply', 'reply'],
  ['New note', 'mentions'],
  ['Wallet', 'quick-zaps'],
  ['Search emoji', 'emoji-picker'],
  ['Open author’s profile', 'profile'],
  ['Search notifications', 'notification-search']
]);

function keys(container, binding) {
  container.replaceChildren();
  for (const key of binding.split('|')) {
    const cap = document.createElement('kbd');
    cap.textContent = key;
    container.append(cap);
  }
}

function showPreview(entry) {
  preview.querySelector('h3').textContent = entry.title;
  keys(preview.querySelector('.binding'), entry.binding);
  const image = preview.querySelector('img');
  image.alt = entry.title + ' in Feather Desktop';
  const file = previews.get(entry.title);
  image.src = file === 'gallery' ? '/desktop/gallery.webp' : '/desktop/previews/' + file + '.png';
  preview.showModal();
}

function normalize(text) {
  return text.toLowerCase().trim().replace(/\s*\+\s*/g, '+').replaceAll('−', '-');
}

function setupPalette() {
  const commands = [];
  const topics = palette.querySelector('.topics');
  for (const [group, rows] of Object.entries(bindings)) {
    const button = document.createElement('button');
    button.textContent = group;
    button.addEventListener('click', () => {
      input.value = group;
      input.focus();
      input.select();
      search();
    });
    topics.append(button);
    for (const [binding, title] of rows) {
      commands.push({ group, title, binding, available: previews.has(title) });
    }
  }

  let matches = [];
  let selected = -1;
  function select(index) {
    results.children[selected]?.setAttribute('aria-selected', 'false');
    selected = index;
    const row = results.children[index];
    const entry = matches[index];
    if (!row) {
      input.removeAttribute('aria-activedescendant');
      hint.textContent = '';
      return;
    }
    input.setAttribute('aria-activedescendant', row.id);
    row.setAttribute('aria-selected', 'true');
    hint.textContent = entry.available ? '↵ Preview' : 'App only';
    row.scrollIntoView({ block: 'nearest', behavior: 'instant' });
  }

  function search() {
    const query = normalize(input.value);
    topics.hidden = !!query;
    const words = query.split(/\s+/);
    const rank = entry => {
      const title = normalize(entry.title);
      return title === query || normalize(entry.binding).split('|').includes(query)
        ? 0 : title.startsWith(query) ? 1 : 2;
    };
    matches = commands.filter(entry => {
      if (!query) return true;
      if (query.length === 1) return normalize(entry.binding).split('|').includes(query);
      const text = normalize([entry.title, entry.binding].join(' '));
      const topic = normalize(entry.group);
      return query === topic || words.every(word =>
        text.includes(word) || (words.length > 1 && topic.includes(word)));
    });
    // Match the desktop palette: runnable entries first, then app-only keys.
    matches.sort((a, b) => Number(b.available) - Number(a.available) || (query ? rank(a) - rank(b) : 0));
    const rows = matches.map((entry, index) => {
      const row = document.createElement('div');
      row.id = 'result-' + index;
      row.setAttribute('role', 'option');
      row.setAttribute('aria-selected', 'false');
      if (!entry.available) row.setAttribute('aria-disabled', 'true');
      const name = document.createElement('span');
      name.textContent = entry.title;
      const topic = document.createElement('small');
      topic.textContent = entry.group;
      const binding = document.createElement('span');
      binding.className = 'binding';
      keys(binding, entry.binding);
      row.append(name, topic, binding);
      return row;
    });
    selected = -1;
    results.replaceChildren(...rows);
    results.scrollTop = 0;
    palette.querySelector('.empty').hidden = !!matches.length;
    select(matches.length ? 0 : -1);
  }

  const trigger = document.querySelector('.palette-search');
  const field = trigger.querySelector('input');
  let active = false;
  function open() {
    // The browser restores focus to the field before firing close.
    // Ignore that focus event so Escape can dismiss the palette.
    if (active) return;
    active = true;
    input.value = field.value;
    field.value = '';
    palette.showModal();
    search();
  }

  palette.addEventListener('close', () => { active = false; });
  field.addEventListener('focus', open);
  field.addEventListener('click', open);
  field.addEventListener('input', open);
  trigger.hidden = false;
  for (const dialog of [palette, preview]) {
    dialog.querySelector('button').addEventListener('click', () => dialog.close());
    dialog.addEventListener('click', event => {
      if (event.target === dialog) dialog.close();
    });
  }
  preview.addEventListener('close', () => input.focus());
  palette.addEventListener('cancel', event => {
    if (!input.value) return;
    event.preventDefault();
    input.value = '';
    input.focus();
    search();
  });
  document.addEventListener('keydown', event => {
    if (event.defaultPrevented || event.isComposing || event.altKey || preview.open) return;
    const question = event.key === '?' && !event.ctrlKey && !event.metaKey;
    const chord = (event.ctrlKey || event.metaKey) && !event.shiftKey && event.key.toLowerCase() === 'k';
    if (!question && !chord) return;
    if (question && (palette.open || event.target.matches('input, textarea, [contenteditable]'))) return;
    event.preventDefault();
    if (palette.open) input.select();
    else open();
  });
  input.addEventListener('input', search);
  input.addEventListener('keydown', event => {
    if (event.isComposing) return;
    if (event.key === 'Enter') {
      event.preventDefault();
      if (!event.repeat && matches[selected]?.available) showPreview(matches[selected]);
      return;
    }
    const step = Math.max(1, Math.floor(results.clientHeight / 48) - 1);
    const move = { ArrowUp: -1, ArrowDown: 1, PageUp: -step, PageDown: step }[event.key];
    if (!move || !matches.length) return;
    event.preventDefault();
    select(Math.max(0, Math.min(matches.length - 1, selected + move)));
  });
  results.addEventListener('click', event => {
    const row = event.target.closest('[role=option]');
    if (!row) return;
    input.focus({ preventScroll: true });
    select(Number(row.id.slice('result-'.length)));
    if (matches[selected].available) showPreview(matches[selected]);
  });
}

setupPalette();
