// Makes the mockups clickable. Not app code.
const root = document.documentElement, params = new URLSearchParams(location.search);
const saved = k => { try { return localStorage.getItem(k); } catch { return null; } };
function set(key, value) {
  // The component sheet shows light and dark together, so the page itself stays light.
  if (key === 'mode' && 'both' in root.dataset) { root.dataset.mode = 'light'; return; }
  if (key === 'color') document.querySelectorAll('.panel').forEach(p => p.dataset.color = value);
  root.dataset[key] = key === 'mode' && value === 'system' ? (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light') : value;
  if (key === 'text') root.style.setProperty('--font-scale', value === 'large' ? 1.3 : 1);
  if (key === 'lang') root.lang = value;
  try { localStorage.setItem(key, value); } catch {}
  document.querySelectorAll(`[data-set="${key}"]`).forEach(b => {
    const on = b.dataset.value === value;
    b.setAttribute(b.getAttribute('role') === 'radio' ? 'aria-checked' : 'aria-pressed', on);
  });
  document.querySelectorAll('[data-label-hi]').forEach(b => {
    b.dataset.labelEn ??= b.getAttribute('aria-label');
    b.setAttribute('aria-label', root.dataset.lang === 'hi' ? b.dataset.labelHi : b.dataset.labelEn);
  });
  document.querySelectorAll('[data-hint-hi]').forEach(f => {
    f.dataset.hintEn ??= f.placeholder;
    f.placeholder = root.dataset.lang === 'hi' ? f.dataset.hintHi : f.dataset.hintEn;
  });
  document.querySelectorAll('.bottom textarea').forEach(count);
}
// SMS length: 160 characters, or 70 with Hindi or emoji. Long messages are split.
function count(area) {
  const bar = area.closest('.bottom'), out = bar.querySelector('.count'); if (!out) return;
  // Nothing to send, or no SIM chosen: Send is off.
  bar.querySelector('.send').disabled = !area.value.trim() || 'nosim' in bar.dataset;
  if ('mms' in bar.dataset) { out.hidden = true; return; }
  const hindi = /[^\x00-\x7F£¥èéùìòÇØøÅåÄÖÑÜ§äöñüà€]/.test(area.value), n = area.value.length;
  const one = hindi ? 70 : 160, each = hindi ? 67 : 153, parts = n <= one ? 1 : Math.ceil(n / each);
  const left = parts === 1 ? one - n : parts * each - n;
  out.hidden = n === 0;
  out.textContent = root.dataset.lang === 'hi' ? `${left} अक्षर बाकी, ${parts} SMS` : `${left} left, ${parts} SMS`;
}
document.addEventListener('input', e => { if (e.target.matches('textarea')) count(e.target); });

for (const [k, d] of Object.entries({ color: 'blue', mode: 'light', lang: 'en', text: 'normal' })) set(k, params.get(k) || saved(k) || d);

const say = document.body.appendChild(Object.assign(document.createElement('p'), { className: 'sr' })); say.setAttribute('role', 'status');

// An open sheet keeps focus inside it and gives it back when it closes.
function openSheet(s, from) { s.hidden = false; s.from = from; [...s.parentElement.children].forEach(c => c.inert = c !== s); s.querySelector('button')?.focus(); }
function closeSheet(s) { if (!s || s.hidden) return; s.hidden = true; [...s.parentElement.children].forEach(c => c.inert = false); s.from?.focus(); }
document.addEventListener('keydown', e => {
  if (e.key === 'Escape') document.querySelectorAll('.scrim:not([hidden])').forEach(s => { if (s.from) closeSheet(s); });
  if (e.key === 'Enter' && e.target.matches('[role="link"]')) e.target.click();
});

document.addEventListener('click', e => {
  const go = e.target.closest('[data-go]');
  if (go && !go.disabled && !e.target.closest('.code')) { location.href = go.dataset.go; return; }
  const b = e.target.closest('button'); if (!b) return;
  if (b.dataset.set) return set(b.dataset.set, b.dataset.value);
  if (['switch', 'checkbox'].includes(b.getAttribute('role'))) {
    const on = b.getAttribute('aria-checked') !== 'true', app = b.closest('.app'); b.setAttribute('aria-checked', on);
    if ('hides' in b.dataset) app.querySelectorAll('[data-when]').forEach(w => w.hidden = (w.dataset.when === 'hidden') !== on);
    if ('enables' in b.dataset) b.nextElementSibling.disabled = !on;
    if (b.closest('[data-move]')) moveLabel(b.closest('[data-move]'));
    if (b.closest('[data-form]')) checkForm(b.closest('[data-form]'));
    return;
  }
  if (b.matches('.code')) { b.classList.add('copied'); const s = b.querySelector('strong'), t = s.textContent; if (b.dataset.busy) return; b.dataset.busy = 1; s.textContent = say.textContent = root.dataset.lang === 'hi' ? 'कॉपी हुआ' : 'Copied'; setTimeout(() => { s.textContent = t; delete b.dataset.busy; }, 1200); return; }
  if (b.matches('.chip[aria-pressed]')) {
    // The month works together with a category, so it switches by itself.
    if (b.matches('.date')) b.setAttribute('aria-pressed', b.getAttribute('aria-pressed') !== 'true');
    else b.parentElement.querySelectorAll('.chip:not(.date)').forEach(c => c.setAttribute('aria-pressed', c === b));
    if (b.closest('[data-move]')) moveLabel(b.closest('[data-move]'));
    filterResults(b.closest('.app')); return;
  }
  if ('clear' in b.dataset) { b.closest('.scroll').querySelector('[data-recent]').hidden = true; b.closest('.section').hidden = true; return; }
  if (b.matches('.sim-choice')) {
    b.parentElement.querySelectorAll('.sim-choice').forEach(c => c.setAttribute('aria-checked', c === b));
    const app = b.closest('.app'), bar = app.querySelector('.bottom'); if (!bar || !b.closest('.scrim')) return;
    app.querySelector('.sim b').textContent = b.dataset.sim;
    if ('nosim' in bar.dataset) { delete bar.dataset.nosim; app.querySelector('.banner').hidden = true; }
    app.querySelectorAll('textarea').forEach(count); closeSheet(b.closest('.scrim')); b.closest('.scrim').hidden = true; return;
  }
  if (b.matches('.sim')) { const s = b.closest('.app').querySelector('.scrim'); if (s) openSheet(s, b); return; }
  if (b.dataset.peek) { const i = b.parentElement.querySelector('input'); i.type = i.type === 'password' ? 'text' : 'password'; return; }
  const app = b.closest('.app'); if (!app) return;
  if (b.dataset.tab) {
    const s = app.querySelector('.scroll');
    // A second tap on the open tab goes to the top.
    if (b.dataset.tab !== 'more' && b.getAttribute('aria-pressed') === 'true' && s?.scrollTop > 0) s.scrollTo({ top: 0, behavior: 'smooth' });
    else show(app, b.dataset.tab, b);
  }
  if (b.matches('.go-top')) app.querySelector('.scroll')?.scrollTo({ top: 0, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
});

function show(app, tab, from) {
  const sheet = app.querySelector('.scrim');
  if (tab === 'more') { if (!sheet) return; from ? openSheet(sheet, from) : sheet.hidden = false; return; }
  closeSheet(sheet); if (sheet) sheet.hidden = true;
  app.querySelectorAll('.tiles button').forEach(b => b.setAttribute('aria-current', b.dataset.tab === tab));
  app.querySelectorAll('.nav > button').forEach(b => b.setAttribute('aria-pressed', b.dataset.tab === tab || (b.dataset.tab === 'more' && !app.querySelector(`.nav > [data-tab="${tab}"]`))));
  app.querySelectorAll('h2 [data-title]').forEach(t => t.hidden = t.dataset.title !== tab);
  // Write only makes sense in All and People. Reminders gets its own button.
  app.querySelectorAll('[data-on]').forEach(b => b.hidden = !b.dataset.on.split(' ').includes(tab));
  app.querySelectorAll('.empty').forEach(p => p.hidden = p.dataset.for !== tab);
  if (!app.querySelector('.messages')) return;
  const later = app.querySelector('.reminders'); if (later) later.hidden = tab !== 'reminders';
  app.querySelector('.messages').hidden = tab === 'reminders';
  const next = app.querySelector('.next'); if (next) next.hidden = tab !== 'all' && !next.matches('.sorting');
  app.querySelectorAll('.messages li').forEach(l => l.hidden = tab !== 'all' && !(l.dataset.cat || '').split(' ').includes(tab));
  app.querySelectorAll('.messages .day').forEach(d => d.hidden = !d.querySelector('li:not([hidden])'));
  app.querySelector('.scroll').scrollTop = 0;
}
document.querySelectorAll('[data-start]').forEach(a => show(a, a.dataset.start));
document.querySelectorAll('.scrim').forEach(s => s.addEventListener('click', e => { if (e.target === s) { closeSheet(s); s.hidden = true; } }));

// While the list moves, search and write give way to "go to top". It stays 1.8 s after the
// last movement so there is time to tap it. Then search and write return, and ignore taps
// for a moment so a late tap meant for the arrow does not open a new message.
document.querySelectorAll('.app').forEach(app => {
  const s = app.querySelector('.scroll'); if (!s || !app.querySelector('.go-top')) return;
  let t;
  s.addEventListener('scroll', () => {
    const far = s.scrollTop > 160;
    app.classList.toggle('far', far); app.classList.add('moving');
    clearTimeout(t);
    t = setTimeout(() => {
      app.classList.remove('moving'); app.classList.add('settling');
      setTimeout(() => app.classList.remove('settling'), 400);
    }, far ? 1800 : 350);
  });
});

// Chats open at the newest message.
document.querySelectorAll('.talk').forEach(t => t.parentElement.scrollTop = t.parentElement.scrollHeight);

// Move sheet: the button is off until a new place is chosen, and says how much will move.
function moveLabel(sheet) {
  const rule = sheet.querySelector('.check').getAttribute('aria-checked') === 'true';
  sheet.querySelector('.stack .button').disabled = !sheet.querySelector('.chip[aria-pressed="true"]');
  sheet.querySelectorAll('[data-when]').forEach(w => w.hidden = (w.dataset.when === 'rule') !== rule);
}

// Passphrase form
function checkForm(form) {
  const [a, b] = ['a', 'b'].map(k => form.querySelector(`[data-pass="${k}"]`)), same = a.value === b.value;
  const wrong = b.value.length > 0 && !same;
  form.querySelector('.help.error').hidden = !wrong; b.closest('.field').classList.toggle('error', wrong);
  const go = form.parentElement.querySelector('.stack .button');
  if (go) go.disabled = !(same && a.value.length >= 8 && form.querySelector('.check').getAttribute('aria-checked') === 'true');
}
document.querySelectorAll('[data-form]').forEach(f => { checkForm(f); f.addEventListener('input', () => checkForm(f)); if (f.parentElement.querySelector('.keyboard')) f.scrollTop = f.scrollHeight; });

// Search results: a category and the month can be on together.
function filterResults(app) {
  const list = app.querySelector('[data-search] ul:not([hidden])'); if (!list) return;
  const cat = app.querySelector('.chip[data-f][aria-pressed="true"]').dataset.f, month = app.querySelector('.date').getAttribute('aria-pressed') === 'true';
  let n = 0;
  list.querySelectorAll('li').forEach(l => { l.hidden = (cat !== 'all' && l.dataset.cat !== cat) || (month && l.dataset.month !== 'dec'); if (!l.hidden) n++; });
  app.querySelector('[data-count]').textContent = n;
}
if (params.get('q')) document.querySelectorAll('[data-search]').forEach(r => {
  r.querySelectorAll('ul').forEach(u => { u.hidden = u.dataset.q !== params.get('q'); if (!u.hidden) r.parentElement.querySelector('.field input').value = u.dataset.text; });
  filterResults(r.parentElement);
});

// New message: carry the person picked, or the number typed, into the draft.
const write = document.querySelector('#write .person');
if (write && (params.has('to') || params.has('num'))) {
  const row = document.querySelectorAll('#pick .reminder')[params.get('to') ?? -1];
  write.querySelector('b').textContent = row ? row.querySelector('b').textContent : params.get('num');
  write.querySelector('small').textContent = row ? row.querySelector('p').textContent : (root.dataset.lang === 'hi' ? 'संपर्कों में नहीं' : 'Not in your contacts');
}

// Live counts on the sorting screen. The rows always add up to the total.
document.querySelectorAll('[data-live]').forEach(app => {
  const total = 3180, full = { people: 700, money: 986, orders: 382, codes: 604, offers: 508 }; let n = 1240;
  const paint = () => {
    const part = {}; let sum = 0;
    for (const k in full) sum += part[k] = Math.floor(full[k] * n / total);
    part.money += n - sum; part.all = n;
    for (const k in part) app.querySelector(`[data-n="${k}"]`).textContent = part[k].toLocaleString('en-IN');
    app.querySelector('.progress i').style.width = n / total * 100 + '%';
    app.querySelector('.progress').setAttribute('aria-valuenow', Math.round(n / total * 100));
    app.querySelectorAll('[data-when]').forEach(w => w.hidden = (w.dataset.when === 'done') !== (n === total));
  };
  paint();
  const t = setInterval(() => { n = Math.min(total, n + 23); paint(); if (n === total) { clearInterval(t); say.textContent = root.dataset.lang === 'hi' ? 'सब व्यवस्थित हो गया' : 'All sorted'; } }, 250);
});
