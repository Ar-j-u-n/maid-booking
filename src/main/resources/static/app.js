'use strict';

/* Maid booking, customer app. A small hash-routed single page over /api/v1.
   Times are the customer's local times (browser time zone). */

const API = '/api/v1';
const DURATIONS = [[30, '30 min'], [60, '1 hr'], [90, '1.5 hr'], [120, '2 hr'], [180, '3 hr']];
const FIRST_SLOT = 7 * 60;
const LAST_SLOT = 21 * 60;
const FACE_COLOURS = ['#0A7D63', '#3557C9', '#B4436C', '#8A5CD0', '#C26A0E', '#227A99', '#5D7A1F'];

/* Refund rules as configured in application.yml (cancellation.*). Used only to preview a refund;
   the server decides the real amount and the app shows that afterwards. */
const POLICY = { fullHours: 24, partialHours: 2, partialPercent: 50 };

const ICONS = {
  CLEANING: '<path d="M15.5 3l-3.2 6.6"/><path d="M8.2 9.6h7.2l2.6 10.9H5.6z"/><path d="M9.6 14.5v6M13.4 14.5v6"/>',
  DEEP_CLEANING: '<path d="M11 3l1.9 4.9 4.9 1.9-4.9 1.9L11 16.6l-1.9-4.9L4.2 9.8l4.9-1.9z"/><path d="M18.5 14.5l.9 2.3 2.3.9-2.3.9-.9 2.3-.9-2.3-2.3-.9 2.3-.9z"/>',
  COOKING: '<path d="M4 10.5h16V15a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5z"/><path d="M2.5 10.5h19"/><path d="M9 3.5c0 1.6 1.2 1.6 1.2 3.2M13.8 3.5c0 1.6 1.2 1.6 1.2 3.2"/>',
  LAUNDRY: '<path d="M8.5 3.5L12 5.2l3.5-1.7 5 3.7-2.8 3.4-2-1.1V20.5H8.3V9.5l-2 1.1-2.8-3.4z"/>',
  DISHWASHING: '<circle cx="12" cy="13" r="7.5"/><circle cx="12" cy="13" r="3.8"/><path d="M18 2.8c1.3 1.6 1.9 2.6 1.9 3.4a1.9 1.9 0 0 1-3.8 0c0-.8.6-1.8 1.9-3.4z"/>',
  BABYSITTING: '<circle cx="12" cy="13" r="7.5"/><path d="M9.2 15.2c1.5 1.3 4.1 1.3 5.6 0"/><path d="M9.5 11.5h.01M14.5 11.5h.01"/><path d="M12 5.5c-.2-1.5.8-2.5 2.1-2.2"/>',
  ELDER_CARE: '<path d="M12 10.6c-1-1.9-4.4-1.7-4.4.8 0 2.3 4.4 4.7 4.4 4.7s4.4-2.4 4.4-4.7c0-2.5-3.4-2.7-4.4-.8z"/><path d="M2.5 14.5l3 1.5 4 4.5h6l6-4.5"/>',
};
const SERVICE_NAMES = {
  CLEANING: 'Cleaning', DEEP_CLEANING: 'Deep cleaning', COOKING: 'Cooking', LAUNDRY: 'Laundry',
  DISHWASHING: 'Dishes', BABYSITTING: 'Babysitting', ELDER_CARE: 'Elder care',
};
const SERVICE_LINES = {
  CLEANING: 'Sweeping, mopping, dusting', DEEP_CLEANING: 'Kitchen, bathrooms, corners', COOKING: 'Home-style meals',
  LAUNDRY: 'Wash, dry, fold', DISHWASHING: 'Utensils and sink', BABYSITTING: 'Care while you are busy', ELDER_CARE: 'Company and help at home',
};
const icon = (name, extra = '') => `<svg viewBox="0 0 24 24" aria-hidden="true" ${extra}>${ICONS[name] || ''}</svg>`;
const UI = {
  back: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M15 5l-7 7 7 7"/></svg>',
  chevron: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6"/></svg>',
  right: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M9 5l7 7-7 7"/></svg>',
  pin: '<svg class="pin" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 21s-7-6.2-7-11.5a7 7 0 0 1 14 0C19 14.8 12 21 12 21z"/><circle cx="12" cy="9.5" r="2.5"/></svg>',
  star: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2.8l2.8 5.9 6.4.8-4.7 4.4 1.2 6.4L12 17.2l-5.7 3.1 1.2-6.4-4.7-4.4 6.4-.8z"/></svg>',
  clock: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/></svg>',
  shield: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3l7.5 3v5.5c0 4.6-3.2 8.2-7.5 9.5-4.3-1.3-7.5-4.9-7.5-9.5V6z"/><path d="M8.8 12l2.2 2.2 4.2-4.4"/></svg>',
  wallet: '<svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="6" width="18" height="14" rx="3"/><path d="M3 10h18M16.5 15h.01"/></svg>',
  repeat: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M17 3l3 3-3 3"/><path d="M4 11V9a3 3 0 0 1 3-3h13"/><path d="M7 21l-3-3 3-3"/><path d="M20 13v2a3 3 0 0 1-3 3H4"/></svg>',
  alert: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7.5v5.5M12 16.5h.01"/></svg>',
  calendar: '<svg viewBox="0 0 24 24" aria-hidden="true"><rect x="4" y="5" width="16" height="16" rx="3"/><path d="M8 3v4M16 3v4M4 10h16"/></svg>',
  search: '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="6.5"/><path d="M20 20l-4.2-4.2"/></svg>',
};
const METHODS = {
  UPI: { name: 'UPI', note: 'Any UPI app', field: 'vpa', label: 'UPI ID', sample: 'customer@okbank', logo: 'UPI' },
  CARD: { name: 'Card', note: 'Saved card token (test mode)', field: 'cardToken', label: 'Card token', sample: 'tok_visa_4242', logo: 'CARD' },
  WALLET: { name: 'Wallet', note: 'Paytm, PhonePe and others', field: 'walletId', label: 'Wallet ID', sample: 'paytm-123', logo: '₹' },
};

const S = {
  maids: [],
  byId: new Map(),
  locality: null,
  freeNow: null,       // { locality, count } once looked up; count is null if the lookup failed
  bookings: [],
  payments: new Map(),
  loaded: false,
  flow: null,          // the booking being put together
  results: [],
  checkout: null,      // { bookingId, occId, method, value, key, error }
  bookingsTab: 'upcoming',
};

/* ---------- Helpers ---------- */

const $ = (sel, root = document) => root.querySelector(sel);
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) =>
  ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const money = (v) => '₹' + Number(v).toLocaleString('en-IN', { maximumFractionDigits: 2 });
/** The signed-in customer's number, for the avatar and account page; empty when signed out. */
const customer = () => SignIn.session('CUSTOMER')?.account?.mobile || '';
const signedIn = () => Boolean(SignIn.session('CUSTOMER'));
const randomKey = () => 'pay-' + Math.random().toString(36).slice(2, 10);
const pad2 = (n) => String(n).padStart(2, '0');
const dateKey = (d) => `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
const at = (key, minutes) => { const [y, m, d] = key.split('-').map(Number); return new Date(y, m - 1, d, 0, minutes); };
const addDays = (key, n) => { const [y, m, d] = key.split('-').map(Number); return dateKey(new Date(y, m - 1, d + n)); };
const hm = (minutes) => `${pad2(Math.floor(minutes / 60))}:${pad2(minutes % 60)}`;
const fmt = (d, opts) => new Intl.DateTimeFormat('en-IN', opts).format(new Date(d));
const fmtTime = (d) => new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(d));
const fmtDay = (d) => {
  const key = dateKey(new Date(d));
  const today = dateKey(new Date());
  if (key === today) return 'Today';
  if (key === addDays(today, 1)) return 'Tomorrow';
  return fmt(d, { weekday: 'short', day: 'numeric', month: 'short' });
};
/** For sentences: "today", "tomorrow" or "on Mon, 21 Dec". */
const onDay = (d) => { const day = fmtDay(d); return day === 'Today' || day === 'Tomorrow' ? day.toLowerCase() : `on ${day}`; };
const fmtSlot = (start, end) => `${fmtDay(start)}, ${fmtTime(start)}–${fmtTime(end)}`;
const durationText = (min) => (min < 60 ? `${min} min` : `${Number((min / 60).toFixed(1))} hr`);
const faceColour = (id) => FACE_COLOURS[[...id].reduce((h, c) => (h * 31 + c.charCodeAt(0)) >>> 0, 7) % FACE_COLOURS.length];
const face = (maid, size = '') => `<span class="face ${size}" style="background:${faceColour(maid.id)}" aria-hidden="true">${esc(maid.name.charAt(0))}</span>`;
const initials = (s) => s.replace(/[^a-z0-9]/gi, '').slice(0, 2).toUpperCase() || 'ME';

/* ---------- API ---------- */

class ApiError extends Error {
  constructor(status, problem) { super(problem?.detail || problem?.title || `HTTP ${status}`); this.status = status; this.problem = problem || {}; }
}
async function api(method, path, { body, headers = {} } = {}) {
  const init = { method, headers: { Accept: 'application/json', ...SignIn.header('CUSTOMER'), ...headers } };
  if (body !== undefined) { init.headers['Content-Type'] = 'application/json'; init.body = JSON.stringify(body); }
  let res;
  try { res = await fetch(API + path, init); } catch {
    throw new ApiError(0, { title: 'No connection', detail: 'The booking server isn’t reachable. Check it is running, then try again.' });
  }
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  if (res.status === 401) {
    // Never signed in, or the session ended: sign in on the account page, then try again.
    SignIn.forget('CUSTOMER');
    location.hash = '#/account';
  }
  if (!res.ok) throw new ApiError(res.status, data);
  return { data, status: res.status, replayed: res.headers.get('Idempotent-Replayed') === 'true' };
}

let toastTimer;
function toast(title, text = '', isError = false) {
  const el = $('#toast');
  el.innerHTML = `<i></i><div><b>${esc(title)}</b>${text ? `<span>${esc(text)}</span>` : ''}</div>`;
  el.classList.toggle('is-error', isError);
  el.hidden = false;
  el.style.animation = 'none'; void el.offsetWidth; el.style.animation = '';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { el.hidden = true; }, isError ? 6500 : 4000);
}
async function busy(button, work) {
  if (button) button.disabled = true;
  try { return await work(); } finally { if (button && button.isConnected) button.disabled = false; }
}

/* ---------- Data ---------- */

async function loadMaids() {
  const { data } = await api('GET', '/maids');
  S.maids = data;
  S.byId = new Map(data.map((m) => [m.id, m]));
  const localities = localityCounts();
  const saved = localStorage.getItem('maid-booking.locality');
  if (!localities.has(S.locality)) {
    S.locality = localities.has(saved) ? saved : [...localities.keys()][0] ?? null;
  }
}
function localityCounts() {
  const counts = new Map();
  for (const m of S.maids) counts.set(m.locality, (counts.get(m.locality) || 0) + 1);
  return new Map([...counts].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])));
}
async function loadBookings() {
  if (!signedIn()) { S.bookings = []; return; }
  // The server lists the signed-in customer's own bookings, whatever id is asked for.
  const { data } = await api('GET', '/bookings');
  const payments = await Promise.all(data.map((b) => api('GET', `/bookings/${b.id}/payments`).then((r) => r.data).catch(() => [])));
  S.bookings = data;
  data.forEach((b, i) => S.payments.set(b.id, payments[i]));
}
async function loadFreeNow() {
  const locality = S.locality;
  if (!locality) return;
  const start = new Date();
  const end = new Date(start.getTime() + 60 * 60000);
  try {
    const { data } = await api('GET', `/maids/search?${new URLSearchParams({
      locality: S.locality, service: 'CLEANING', start: start.toISOString(), end: end.toISOString() })}`);
    S.freeNow = { locality, count: data.length };
  } catch { S.freeNow = { locality, count: null }; }
}

/* A booking's visits that still matter, and the next one. */
const liveVisits = (b) => b.occurrences.filter((o) => o.status !== 'CANCELLED');
const upcomingVisits = (b) => liveVisits(b).filter((o) => new Date(o.end) > new Date());
const nextVisit = (b) => upcomingVisits(b)[0];
const isUpcoming = (b) => upcomingVisits(b).length > 0;

function visitStatus(o) {
  if (o.status === 'CANCELLED') return ['st-off', 'Cancelled'];
  if (new Date(o.end) <= new Date()) return o.status === 'CONFIRMED' ? ['st-off', 'Completed'] : ['st-off', 'Missed'];
  if (o.status === 'PENDING_PAYMENT') return ['st-pay', 'Pay now'];
  if (new Date(o.start) <= new Date()) return ['st-ok', 'In progress'];
  return ['st-ok', 'Confirmed'];
}
function bookingStatus(b) {
  if (b.status === 'CANCELLED') return ['st-off', 'Cancelled'];
  const next = nextVisit(b);
  if (!next) return ['st-off', 'Completed'];
  if (upcomingVisits(b).some((o) => o.status === 'PENDING_PAYMENT')) return ['st-pay', 'Pay now'];
  return visitStatus(next);
}
const pill = ([cls, text]) => `<span class="status ${cls}">${esc(text)}</span>`;

/* ---------- Router ---------- */

const ROUTES = [
  [/^#?\/?$/, home],
  [/^#\/book$/, bookFlow],
  [/^#\/maids$/, maidResults],
  [/^#\/pay\/([^/]+)\/([^/]+)$/, checkout],
  [/^#\/done\/([^/]+)\/([^/]+)$/, done],
  [/^#\/bookings$/, bookingsScreen],
  [/^#\/booking\/([^/]+)$/, bookingDetail],
  [/^#\/account$/, account],
];

function go(hash) { if (location.hash === hash) render(); else location.hash = hash; }

async function render() {
  const hash = location.hash || '#/';
  const route = ROUTES.find(([re]) => re.test(hash)) || ROUTES[0];
  const params = hash.match(route[0]).slice(1);
  const view = await route[1](...params);
  if (!view) return;
  const app = $('#app');
  $('#screen').innerHTML = view.html;
  const cta = $('#cta');
  cta.innerHTML = view.cta || '';
  cta.hidden = !view.cta;
  app.classList.toggle('has-cta', !!view.cta);
  app.classList.toggle('no-tabs', !view.tab);
  document.querySelectorAll('.tabs a').forEach((a) => {
    if (a.dataset.tab === view.tab) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
  });
  document.title = view.title ? `${view.title} · Maid booking` : 'Maid booking';
  if (!view.keepScroll) window.scrollTo(0, 0);
  view.after?.();
}

/* ---------- Screens ---------- */

async function home() {
  const localities = localityCounts();
  const upcoming = S.bookings.filter(isUpcoming)
    .sort((a, b) => new Date(nextVisit(a).start) - new Date(nextVisit(b).start));
  const soon = upcoming[0];

  if (!S.maids.length) {
    return {
      tab: 'home', html: `
      <div class="home-head">
        <div class="location"><small>Your area</small><span>Not set</span></div>
        <a class="avatar" href="#/account" aria-label="Account">${esc(initials(customer()))}</a>
      </div>
      <div class="empty">
        <div class="art">${icon('CLEANING')}</div>
        <h2>No maids in the app yet</h2>
        <p>An admin onboards professionals from the ops console.</p>
        <a class="btn" href="/ops.html">Open ops console</a>
      </div>`,
    };
  }

  const looked = S.freeNow?.locality === S.locality;
  const free = looked ? S.freeNow.count : null;
  const live = !looked ? '<span class="live is-none"><i></i>Checking who’s free…</span>'
    : free === null ? ''
      : free > 0 ? `<span class="live"><i></i>${free === 1 ? '1 maid' : `${free} maids`} free right now</span>`
        : '<span class="live is-none"><i></i>Everyone’s busy right now</span>';

  const next = soon ? nextVisit(soon) : null;
  const nextMaid = soon ? S.byId.get(soon.maidId) : null;
  const tiles = Object.keys(SERVICE_NAMES).map((s) => `
    <button class="service" data-action="start" data-service="${s}">
      <span class="service-icon">${icon(s)}</span>${SERVICE_NAMES[s]}
    </button>`).join('');

  return {
    tab: 'home', html: `
    <div class="home-head">
      <button class="location" data-action="pick-locality" aria-label="Change area, now ${esc(S.locality)}">
        <small>Your area</small>
        <span>${UI.pin}${esc(S.locality)}${UI.chevron}</span>
      </button>
      <a class="avatar" href="#/account" aria-label="Account">${esc(initials(customer()))}</a>
    </div>

    <section class="hero" aria-labelledby="hero-title">
      ${live}
      <h1 id="hero-title">House help, at your door today.</h1>
      <p>Verified maids in ${esc(S.locality)}, ${localities.get(S.locality)} on call. Book for now, later, or every week.</p>
      <button class="btn btn-light" data-action="start" data-service="CLEANING" data-when="${free ? 'NOW' : 'LATER'}">
        ${free ? 'Book a maid now' : 'Book for later'}</button>
    </section>

    ${next ? `
    <section class="section" aria-labelledby="next-title">
      <div class="section-head"><h2 id="next-title">Your next visit</h2></div>
      <a class="card next-visit" href="#/booking/${soon.id}">
        <span class="svc-ico">${icon(soon.service)}</span>
        <span class="grow">
          <span class="when">${esc(fmtSlot(next.start, next.end))}</span>
          <span class="muted" style="display:block">${esc(SERVICE_NAMES[soon.service])} with ${esc(nextMaid?.name || 'your maid')}</span>
        </span>
        ${pill(visitStatus(next))}
      </a>
    </section>` : ''}

    <section class="section" aria-labelledby="svc-title">
      <div class="section-head"><h2 id="svc-title">What do you need?</h2></div>
      <div class="services">${tiles}</div>
    </section>

    <section class="section" aria-label="How booking works">
      <div class="promises">
        <div class="promise">${UI.shield}<div><b>Free cancellation 24 hours ahead</b><span>Half back up to 2 hours before. After that, no refund.</span></div></div>
        <div class="promise">${UI.wallet}<div><b>Pay per visit</b><span>UPI, card or wallet. Repeating bookings are paid one visit at a time.</span></div></div>
      </div>
    </section>`,
    after: () => {
      if (looked) return;
      loadFreeNow().then(() => { if (['', '#', '#/'].includes(location.hash)) render(); });
    },
  };
}

function startFlow(service, when = 'LATER') {
  const now = new Date();
  let date = dateKey(now);
  const nextHalf = Math.ceil((now.getHours() * 60 + now.getMinutes() + 30) / 30) * 30;
  let time = nextHalf <= LAST_SLOT - 60 ? Math.max(nextHalf, FIRST_SLOT) : null;
  if (time === null || time > 18 * 60) { date = addDays(date, 1); time = 10 * 60; }
  S.flow = { service, when, date, time, duration: 120, frequency: 'WEEKLY', visits: 4, minRating: false, gender: '' };
  go('#/book');
}

function flowWindow(f = S.flow) {
  if (f.when === 'NOW') {
    const start = new Date();
    return { start, end: new Date(start.getTime() + f.duration * 60000) };
  }
  const start = at(f.date, f.time);
  return { start, end: new Date(start.getTime() + f.duration * 60000) };
}
function flowSummary(f = S.flow) {
  const { start, end } = flowWindow(f);
  if (f.when === 'NOW') return [`Starts now, ${durationText(f.duration)}`, `Until about ${fmtTime(end)}`];
  if (f.when === 'REPEAT') {
    const every = f.frequency === 'DAILY' ? 'Every day' : `Every ${fmt(start, { weekday: 'long' })}`;
    return [`${every}, ${fmtTime(start)}–${fmtTime(end)}`, `${f.visits} visits from ${fmtDay(start)}`];
  }
  return [fmtSlot(start, end), durationText(f.duration)];
}

async function bookFlow() {
  if (!S.flow) { startFlow('CLEANING'); return null; }
  const f = S.flow;
  const today = dateKey(new Date());
  const minStart = Date.now() + 15 * 60000;
  const svcChips = Object.keys(SERVICE_NAMES).map((s) =>
    `<button class="chip" data-action="flow" data-key="service" data-value="${s}" aria-pressed="${f.service === s}">${SERVICE_NAMES[s]}</button>`).join('');
  const whens = [['NOW', 'Now', 'In minutes'], ['LATER', 'Later', 'Pick a slot'], ['REPEAT', 'Repeat', 'Weekly or daily']]
    .map(([v, t, s]) => `<button data-action="flow" data-key="when" data-value="${v}" aria-pressed="${f.when === v}">${t}<small>${s}</small></button>`).join('');
  const dates = Array.from({ length: 14 }, (_, i) => addDays(today, i)).map((key) => {
    const d = at(key, 0);
    const top = i18nTop(key, today);
    return `<button class="chip date-pill" data-action="flow" data-key="date" data-value="${key}" aria-pressed="${f.date === key}"
      aria-label="${fmt(d, { weekday: 'long', day: 'numeric', month: 'long' })}"><small>${top}</small><b>${d.getDate()}</b></button>`;
  }).join('');
  const times = [];
  for (let m = FIRST_SLOT; m <= LAST_SLOT - 30; m += 30) {
    const past = at(f.date, m).getTime() < minStart;
    times.push(`<button class="chip" data-action="flow" data-key="time" data-value="${m}" aria-pressed="${f.time === m}" ${past ? 'disabled' : ''}>${hm(m)}</button>`);
  }
  const durs = DURATIONS.map(([v, t]) =>
    `<button class="chip" data-action="flow" data-key="duration" data-value="${v}" aria-pressed="${f.duration === v}">${t}</button>`).join('');
  const [line1, line2] = flowSummary();
  const timeOk = f.when === 'NOW' || (f.time !== null && at(f.date, f.time).getTime() >= minStart);

  return {
    title: 'Book', html: `
    <header class="topbar">
      <button class="icon-btn" data-action="back" aria-label="Back">${UI.back}</button>
      <h1>${esc(SERVICE_NAMES[f.service])}</h1>
    </header>
    <div class="pad">
      <p class="muted">${esc(SERVICE_LINES[f.service])}. ${esc(S.locality)}.</p>
      <div class="flow-block"><div class="chips" role="group" aria-label="Service">${svcChips}</div></div>

      <div class="flow-block">
        <span class="label">When</span>
        <div class="segmented" role="group" aria-label="When">${whens}</div>
      </div>

      ${f.when === 'NOW' ? `
      <div class="flow-block when-note">${UI.clock}The nearest free maid starts as soon as you book.</div>` : `
      <div class="flow-block">
        <span class="label">${f.when === 'REPEAT' ? 'First visit' : 'Date'}</span>
        <div class="chips" role="group" aria-label="Date">${dates}</div>
      </div>
      <div class="flow-block">
        <span class="label">Start time</span>
        <div class="time-grid" role="group" aria-label="Start time">${times.join('')}</div>
      </div>`}

      <div class="flow-block">
        <span class="label">How long</span>
        <div class="chips wrap" role="group" aria-label="Duration">${durs}</div>
      </div>

      ${f.when === 'REPEAT' ? `
      <div class="flow-block">
        <span class="label">Repeat</span>
        <div class="chips wrap" role="group" aria-label="Repeat">
          <button class="chip" data-action="flow" data-key="frequency" data-value="WEEKLY" aria-pressed="${f.frequency === 'WEEKLY'}">Every week</button>
          <button class="chip" data-action="flow" data-key="frequency" data-value="DAILY" aria-pressed="${f.frequency === 'DAILY'}">Every day</button>
        </div>
      </div>
      <div class="flow-block row-between">
        <div><span class="label" style="margin:0">Number of visits</span><span class="fine">Each visit is paid separately</span></div>
        <div class="stepper">
          <button data-action="visits" data-step="-1" aria-label="Fewer visits" ${f.visits <= 2 ? 'disabled' : ''}>−</button>
          <output aria-live="polite">${f.visits}</output>
          <button data-action="visits" data-step="1" aria-label="More visits" ${f.visits >= 12 ? 'disabled' : ''}>+</button>
        </div>
      </div>` : ''}
    </div>`,
    cta: `<div class="cta-summary"><b>${esc(line1)}</b><span>${esc(line2)}</span></div>
      <button class="btn" data-action="find" ${timeOk ? '' : 'disabled'}>${timeOk ? 'Find maids' : 'Pick a time'}</button>`,
    keepScroll: true,
  };
}
function i18nTop(key, today) {
  if (key === today) return 'Today';
  return fmt(at(key, 0), { weekday: 'short' });
}

async function findMaids(button) {
  const f = S.flow;
  const { start, end } = flowWindow(f);
  const params = new URLSearchParams({ locality: S.locality, service: f.service, start: start.toISOString(), end: end.toISOString() });
  if (f.minRating) params.set('minRating', '4.5');
  if (f.gender) params.set('gender', f.gender);
  await busy(button, async () => {
    try {
      const { data } = await api('GET', `/maids/search?${params}`);
      S.results = data;
      S.resultsFor = { ...f };
      go('#/maids');
    } catch (err) { toast('Couldn’t search', err.message, true); }
  });
}

async function maidResults() {
  if (!S.flow) { go('#/'); return null; }
  const f = S.flow;
  const [line1, line2] = flowSummary();
  const hours = f.duration / 60;
  const filters = `
    <div class="chips" role="group" aria-label="Filters">
      <button class="chip" data-action="filter" data-key="minRating" aria-pressed="${!!f.minRating}">Rated 4.5+</button>
      <button class="chip" data-action="filter" data-key="gender" data-value="FEMALE" aria-pressed="${f.gender === 'FEMALE'}">Women only</button>
      <button class="chip" data-action="filter" data-key="gender" data-value="MALE" aria-pressed="${f.gender === 'MALE'}">Men only</button>
    </div>`;
  const cards = S.results.map((r, i) => {
    const m = r.maid;
    const perVisit = r.quotedPrice;
    const others = m.skills.filter((s) => s !== f.service).map((s) => SERVICE_NAMES[s]);
    return `<article class="maid-card">
      <div class="maid-top">
        ${face(m)}
        <div class="grow">
          <h3>${esc(m.name)}${i === 0 && S.results.length > 1 ? '<span class="best">Top rated</span>' : ''}</h3>
          <div class="meta"><span class="rating">${UI.star}${m.rating.toFixed(1)}</span><span>${esc(m.locality)}</span><span>${money(m.hourlyRate)}/hr</span></div>
        </div>
      </div>
      ${others.length ? `<div class="tags"><span>${esc(SERVICE_NAMES[f.service])}</span>${others.map((s) => `<span>${esc(s)}</span>`).join('')}</div>` : ''}
      <div class="maid-foot">
        <div class="price"><b>${money(perVisit)}</b><span>${f.when === 'REPEAT' ? `per visit, ${f.visits} visits` : `for ${durationText(f.duration)}`}</span></div>
        <button class="btn btn-sm" data-action="book" data-maid="${m.id}">${f.when === 'NOW' ? 'Book now' : 'Book'}</button>
      </div>
    </article>`;
  }).join('');

  return {
    title: 'Available maids', html: `
    <header class="topbar">
      <button class="icon-btn" data-action="back" aria-label="Back">${UI.back}</button>
      <h1>${S.results.length ? `${S.results.length} available` : 'No one’s free'}</h1>
    </header>
    <div class="pad">
      <p class="muted" style="margin-bottom:14px">${esc(SERVICE_NAMES[f.service])}, ${esc(line1.charAt(0).toLowerCase() + line1.slice(1))}. ${esc(line2)}.</p>
      ${filters}
      <div class="maid-list" style="margin-top:16px">
        ${cards || `<div class="empty">
          <div class="art">${UI.search}</div>
          <h2>No maid is free for that slot</h2>
          <p>${f.minRating || f.gender ? 'Try removing a filter, or pick' : 'Try'} another time or a shorter visit.</p>
          <button class="btn btn-soft" data-action="back">Change time</button>
        </div>`}
      </div>
      ${S.results.length ? `<p class="fine" style="margin-top:16px">Prices are for ${durationText(f.duration)} at each maid’s hourly rate (${hours} × rate).</p>` : ''}
    </div>`,
  };
}

async function bookMaid(maidId, button) {
  const f = S.flow;
  const maid = S.byId.get(maidId);
  // The server books for the signed-in customer; the id is sent for older servers that read it.
  const body = { maidId, customerId: SignIn.session('CUSTOMER')?.account?.id, service: f.service };
  if (f.when === 'NOW') { body.type = 'INSTANT'; body.durationMinutes = f.duration; } else {
    const { start, end } = flowWindow(f);
    body.type = f.when === 'REPEAT' ? 'RECURRING' : 'SCHEDULED';
    body.start = start.toISOString();
    body.end = end.toISOString();
    if (f.when === 'REPEAT') body.recurrence = { frequency: f.frequency, count: f.visits };
  }
  await busy(button, async () => {
    try {
      const { data } = await api('POST', '/bookings', { body });
      await loadBookings();
      const first = data.occurrences.find((o) => o.status === 'PENDING_PAYMENT');
      S.checkout = null;
      go(`#/pay/${data.id}/${first.id}`);
    } catch (err) {
      if (err.status === 409 && err.problem.unavailableSlots?.length) {
        const clash = err.problem.unavailableSlots[0].match(/\[(.+?),/);
        toast(`${maid.name} can’t make it`, f.when === 'REPEAT' && clash
          ? `Busy on ${fmtDay(clash[1])}. Try fewer visits or another maid.`
          : 'Someone just booked that time. Pick another maid or time.', true);
        findMaids();
      } else {
        toast('Couldn’t book', err.message, true);
      }
    }
  });
}

async function checkout(bookingId, occId) {
  let booking = S.bookings.find((b) => b.id === bookingId);
  if (!booking) { await loadBookings(); booking = S.bookings.find((b) => b.id === bookingId); }
  if (!booking) { go('#/bookings'); return null; }
  const occ = booking.occurrences.find((o) => o.id === occId);
  const maid = S.byId.get(booking.maidId);
  if (!S.checkout || S.checkout.occId !== occId) {
    S.checkout = { bookingId, occId, method: 'UPI', value: METHODS.UPI.sample, key: randomKey(), error: null };
  }
  const c = S.checkout;
  const index = booking.occurrences.indexOf(occ) + 1;
  const count = booking.occurrences.length;
  const methods = Object.entries(METHODS).map(([k, m]) => `
    <div class="method" role="radio" tabindex="0" aria-checked="${c.method === k}" data-action="method" data-value="${k}">
      <div class="method-head"><span class="logo">${m.logo}</span><span class="grow">${m.name}<small>${m.note}</small></span><span class="radio"></span></div>
      ${c.method === k ? `<label class="field">${m.label}<input id="pay-value" value="${esc(c.value)}" autocomplete="off" spellcheck="false"></label>` : ''}
    </div>`).join('');

  return {
    title: 'Pay', html: `
    <header class="topbar">
      <button class="icon-btn" data-action="back" aria-label="Back">${UI.back}</button>
      <h1>Pay for your visit</h1>
    </header>
    <div class="pad" style="display:grid;gap:22px">
      <div class="card-soft">
        <div class="maid-top" style="margin-bottom:14px">${face(maid)}
          <div class="grow"><h3>${esc(SERVICE_NAMES[booking.service])} with ${esc(maid?.name)}</h3>
          <div class="meta"><span class="rating">${UI.star}${maid?.rating.toFixed(1)}</span><span>${esc(maid?.locality)}</span></div></div>
        </div>
        <div class="summary">
          <div class="summary-row"><span>${count > 1 ? `Visit ${index} of ${count}` : 'When'}</span><b>${esc(fmtSlot(occ.start, occ.end))}</b></div>
          ${count > 1 ? `<div class="summary-row"><span>Later visits</span><b>Pay any time before each one</b></div>` : ''}
          <div class="summary-row summary-total"><span>To pay now</span><b>${money(occ.price)}</b></div>
        </div>
      </div>
      ${c.error ? `<div class="alert" role="alert">${UI.alert}<span>${esc(c.error)}</span></div>` : ''}
      <section aria-labelledby="pm"><h2 id="pm" style="margin-bottom:12px">Pay with</h2><div class="methods" role="radiogroup" aria-labelledby="pm">${methods}</div>
        <p class="fine" style="margin-top:10px">Test mode: anything containing “decline” is refused, so you can see a failed payment.</p>
      </section>
      <div class="promise">${UI.shield}<div><b>Free cancellation up to 24 hours before</b><span>Half back up to 2 hours before.</span></div></div>
    </div>`,
    cta: `<div class="cta-summary"><b>${money(occ.price)}</b><span>${count > 1 ? `Visit ${index} of ${count}` : esc(fmtDay(occ.start))}</span></div>
      <button class="btn" data-action="pay">Pay ${money(occ.price)}</button>`,
    keepScroll: true,
    after: () => {
      const input = $('#pay-value');
      input?.addEventListener('input', () => { S.checkout.value = input.value; });
    },
  };
}

async function pay(button) {
  const c = S.checkout;
  const m = METHODS[c.method];
  c.value = ($('#pay-value')?.value ?? c.value).trim();
  if (!c.value) { c.error = `Enter your ${m.label}.`; render(); return; }
  await busy(button, async () => {
    try {
      const { data } = await api('POST', `/bookings/${c.bookingId}/payments`, {
        body: { occurrenceId: c.occId, method: c.method, details: { [m.field]: c.value } },
        headers: { 'Idempotency-Key': c.key },
      });
      if (data.status === 'FAILED') {
        c.error = `${data.failureReason || 'Payment declined'}. Nothing was charged. Try again or use another method.`;
        c.key = randomKey();
        render();
        return;
      }
      await loadBookings();
      S.checkout = null;
      go(`#/done/${c.bookingId}/${c.occId}`);
    } catch (err) {
      // A network failure keeps the same key, so retrying can never charge twice.
      c.error = err.status === 409 ? err.message : `${err.message} You can retry safely; you won’t be charged twice.`;
      if (err.status === 409) await loadBookings();
      render();
    }
  });
}

async function done(bookingId, occId) {
  const booking = S.bookings.find((b) => b.id === bookingId);
  if (!booking) { go('#/bookings'); return null; }
  const occ = booking.occurrences.find((o) => o.id === occId);
  const maid = S.byId.get(booking.maidId);
  const started = new Date(occ.start) <= new Date();
  const unpaid = upcomingVisits(booking).filter((o) => o.status === 'PENDING_PAYMENT').length;
  return {
    title: 'Booked', html: `
    <div class="done">
      <svg class="tick" viewBox="0 0 112 112" aria-hidden="true">
        <circle class="halo" cx="56" cy="56" r="50"/><circle cx="56" cy="56" r="46"/><path d="M36 57l14 14 27-29"/>
      </svg>
      <h1>You’re booked</h1>
      <p>${started ? `${esc(maid?.name)} is on the way.` : `${esc(maid?.name)} will come ${esc(onDay(occ.start))} at ${fmtTime(occ.start)}.`}
        ${unpaid ? ` ${unpaid} more ${unpaid === 1 ? 'visit is' : 'visits are'} booked; pay for each from Bookings.` : ''}</p>
      <div class="card-soft summary">
        <div class="summary-row"><span>Service</span><b>${esc(SERVICE_NAMES[booking.service])}</b></div>
        <div class="summary-row"><span>When</span><b>${esc(fmtSlot(occ.start, occ.end))}</b></div>
        <div class="summary-row"><span>Paid</span><b>${money(occ.price)}</b></div>
      </div>
    </div>
    <div class="pad" style="display:grid;gap:10px">
      <a class="btn btn-block" href="#/booking/${booking.id}">View booking</a>
      <a class="btn btn-soft btn-block" href="#/">Back to home</a>
    </div>`,
  };
}

async function bookingsScreen() {
  const up = S.bookings.filter(isUpcoming).sort((a, b) => new Date(nextVisit(a).start) - new Date(nextVisit(b).start));
  const past = S.bookings.filter((b) => !isUpcoming(b));
  const list = S.bookingsTab === 'upcoming' ? up : past;
  const cards = list.map((b) => {
    const maid = S.byId.get(b.maidId);
    const v = nextVisit(b) || b.occurrences[b.occurrences.length - 1];
    const n = b.occurrences.length;
    return `<a class="booking-card" href="#/booking/${b.id}">
      <span class="svc-ico">${icon(b.service)}</span>
      <span class="grow">
        <h3>${esc(SERVICE_NAMES[b.service])} with ${esc(maid?.name || 'maid')}</h3>
        <span class="when">${esc(fmtSlot(v.start, v.end))}${n > 1 ? `, ${n} visits` : ''}</span>
      </span>
      <span class="side">${pill(bookingStatus(b))}<span class="amt">${money(b.activeTotal)}</span></span>
    </a>`;
  }).join('');
  return {
    tab: 'bookings', title: 'Bookings', html: `
    <header class="topbar"><h1>Bookings</h1></header>
    <div class="pad">
      <div class="segmented" role="group" aria-label="Show">
        <button data-action="btab" data-value="upcoming" aria-pressed="${S.bookingsTab === 'upcoming'}">Upcoming${up.length ? ` (${up.length})` : ''}</button>
        <button data-action="btab" data-value="past" aria-pressed="${S.bookingsTab === 'past'}">Past and cancelled</button>
      </div>
      <div class="booking-list" style="margin-top:16px">
        ${cards || `<div class="empty"><div class="art">${UI.calendar}</div>
          <h2>${S.bookingsTab === 'upcoming' ? 'Nothing booked yet' : 'No past bookings'}</h2>
          <p>${S.bookingsTab === 'upcoming' ? 'Book a maid and your visits will show up here.' : 'Finished and cancelled bookings show up here.'}</p>
          ${S.bookingsTab === 'upcoming' ? '<a class="btn" href="#/">Book a maid</a>' : ''}</div>`}
      </div>
    </div>`,
  };
}

async function bookingDetail(id) {
  const b = S.bookings.find((x) => x.id === id);
  if (!b) { go('#/bookings'); return null; }
  const maid = S.byId.get(b.maidId);
  const payments = S.payments.get(b.id) || [];
  const upcoming = upcomingVisits(b);
  const visits = b.occurrences.map((o) => {
    const [cls, text] = visitStatus(o);
    const ended = new Date(o.end) <= new Date();
    const acts = [
      o.status === 'PENDING_PAYMENT' && !ended ? `<a class="btn btn-sm" href="#/pay/${b.id}/${o.id}">Pay ${money(o.price)}</a>` : '',
      o.status !== 'CANCELLED' && !ended ? `<button class="btn btn-sm btn-soft" data-action="cancel" data-occ="${o.id}">Cancel</button>` : '',
    ].join('');
    return `<div class="visit ${o.status === 'CANCELLED' ? 'is-off' : ''}">
      <div class="when">${esc(fmtSlot(o.start, o.end))}</div>
      <div class="visit-row">
        <div class="sub">${pill([cls, text])}<span>${money(o.price)}</span></div>
        ${acts.trim() ? `<div class="acts">${acts}</div>` : ''}
      </div>
    </div>`;
  }).join('');
  const payLines = payments.map((p) => {
    const visit = b.occurrences.find((o) => o.id === p.occurrenceId);
    const text = p.status === 'FAILED' ? ['st-bad', 'Declined'] : p.status === 'REFUNDED' ? ['st-ok', `Refunded ${money(p.refundedAmount)}`] : ['st-ok', 'Paid'];
    return `<div class="pay-line"><div>${METHODS[p.method]?.name || p.method}, ${money(p.amount)}
      <span class="fine">${esc(fmt(p.createdAt, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }))}${b.occurrences.length > 1 && visit ? `, for ${esc(fmtDay(visit.start))}` : ''}</span></div>${pill(text)}</div>`;
  }).join('');
  const typeText = b.type === 'RECURRING' ? `${b.occurrences.length} visits` : b.type === 'INSTANT' ? 'Booked for right away' : 'One visit';

  return {
    title: 'Booking', html: `
    <header class="topbar">
      <button class="icon-btn" data-action="back" aria-label="Back">${UI.back}</button>
      <h1>${esc(SERVICE_NAMES[b.service])}</h1>
    </header>
    <div class="detail-hero">
      ${pill(bookingStatus(b))}
      <div class="maid-top">${face(maid)}
        <div class="grow"><h3>${esc(maid?.name)}</h3>
          <div class="meta"><span class="rating">${UI.star}${maid?.rating.toFixed(1)}</span><span>${esc(maid?.locality)}</span><span>${typeText}</span></div></div>
      </div>
    </div>
    <section class="section" aria-labelledby="v-title">
      <div class="section-head"><h2 id="v-title">Visits</h2><span class="muted">${money(b.activeTotal)} in total</span></div>
      <div class="visits">${visits}</div>
      ${upcoming.length > 1 ? `<button class="btn btn-danger-soft btn-block" style="margin-top:14px" data-action="cancel-all">Cancel all ${upcoming.length} upcoming visits</button>` : ''}
    </section>
    ${payLines ? `<section class="section" aria-labelledby="p-title"><div class="section-head"><h2 id="p-title">Payments</h2></div><div>${payLines}</div></section>` : ''}
    <section class="section"><div class="promise">${UI.shield}<div><b>Cancellation policy</b><span>Full refund 24 hours or more before a visit, half back from 2 to 24 hours, nothing after that.</span></div></div></section>`,
    after: () => { S.detailId = b.id; },
  };
}

async function account() {
  const areas = localityCounts();
  return {
    tab: 'account', title: 'Account', html: `
    <header class="topbar"><h1>Account</h1></header>
    <div class="pad" style="display:grid;gap:22px">
      ${signedIn() ? `
      <div class="maid-top"><span class="avatar" style="width:56px;height:56px;font-size:1.125rem">${esc(initials(customer()))}</span>
        <div class="grow"><h3>+91 ${esc(customer())}</h3><span class="muted">${esc(S.locality || 'No area yet')}</span></div></div>
      <button class="btn btn-soft btn-block" data-action="sign-out">Sign out</button>` : `
      <div id="signin-slot"></div>`}
      <div class="list">
        ${areas.size ? `<button data-action="pick-locality"><span>Area<small>${esc(S.locality)}</small></span>${UI.right}</button>` : ''}
        <a href="/ops.html"><span>Ops console<small>Onboard maids, see schedules and every API call</small></span>${UI.right}</a>
        <a href="/swagger-ui.html" target="_blank" rel="noopener"><span>API docs<small>Swagger UI</small></span>${UI.right}</a>
      </div>
    </div>`,
    after: () => {
      const slot = $('#signin-slot');
      if (!slot) return;
      slot.append(SignIn.form('CUSTOMER', {
        lede: 'Sign in with your mobile number to book and see your bookings. In this demo the code is 123456.',
        onDone: async () => {
          await loadBookings();
          toast('Signed in', 'Your bookings are under this number.');
          history.length > 1 ? history.back() : (location.hash = '#/');
        },
      }));
    },
  };
}

/* ---------- Sheets ---------- */

function openSheet(html) {
  const sheet = $('#sheet');
  sheet.innerHTML = `<div class="sheet-body"><div class="grabber" aria-hidden="true"></div>${html}</div>`;
  if (!sheet.open) sheet.showModal();
}
const closeSheet = () => $('#sheet').close();

function pickLocality() {
  const options = [...localityCounts()].map(([name, n]) =>
    `<button class="option" data-action="set-locality" data-value="${esc(name)}" aria-pressed="${name === S.locality}">
      <span>${esc(name)}</span><small>${n} ${n === 1 ? 'maid' : 'maids'}</small></button>`).join('');
  openSheet(`<h2 id="sheet-title">Where do you need help?</h2><div style="display:grid;gap:10px">${options}</div>`);
}

function refundPreview(occs) {
  const now = Date.now();
  let paid = 0, back = 0;
  const rules = new Set();
  for (const o of occs) {
    if (o.status !== 'CONFIRMED') { rules.add('unpaid'); continue; }
    const hours = (new Date(o.start) - now) / 3600000;
    paid += Number(o.price);
    if (hours >= POLICY.fullHours) { back += Number(o.price); rules.add('full'); }
    else if (hours >= POLICY.partialHours) { back += Number(o.price) * POLICY.partialPercent / 100; rules.add('half'); }
    else rules.add('none');
  }
  return { paid, back, rules };
}

function confirmCancel(bookingId, occIds, scope) {
  const b = S.bookings.find((x) => x.id === bookingId);
  const occs = b.occurrences.filter((o) => occIds.includes(o.id));
  const { paid, back, rules } = refundPreview(occs);
  const one = occs.length === 1;
  const title = one ? `Cancel your visit ${onDay(occs[0].start)}?` : `Cancel ${occs.length} upcoming visits?`;
  openSheet(`
    <h2 id="sheet-title">${esc(title)}</h2>
    <div class="refund">
      ${paid ? `<span class="muted">You get back</span><span class="refund-big">${money(back)}</span>
        <span class="muted">of ${money(paid)} paid, to the same payment method.</span>`
        : `<span class="muted">${one ? 'This visit isn’t paid yet, so there’s nothing to refund.' : 'None of these visits are paid yet, so there’s nothing to refund.'}</span>`}
    </div>
    <div class="policy">
      <div class="${rules.has('full') ? 'on' : ''}"><span>24 hours or more before</span><span>Full refund</span></div>
      <div class="${rules.has('half') ? 'on' : ''}"><span>2 to 24 hours before</span><span>${POLICY.partialPercent}% back</span></div>
      <div class="${rules.has('none') ? 'on' : ''}"><span>Less than 2 hours before</span><span>No refund</span></div>
    </div>
    <div class="sheet-actions">
      <button class="btn btn-danger-soft btn-block" data-action="do-cancel" data-booking="${bookingId}" data-scope="${scope}" data-occ="${one ? occs[0].id : ''}">
        ${one ? 'Cancel visit' : `Cancel ${occs.length} visits`}</button>
      <button class="btn btn-soft btn-block" data-action="close-sheet">Keep ${one ? 'it' : 'them'}</button>
    </div>`);
}

async function doCancel(button) {
  const { booking, scope, occ } = button.dataset;
  await busy(button, async () => {
    try {
      const body = scope === 'ENTIRE_SERIES' ? { scope } : { scope, occurrenceId: occ };
      const { data } = await api('POST', `/bookings/${booking}/cancellations`, { body });
      closeSheet();
      const n = data.refunds.length;
      toast(n === 1 ? 'Visit cancelled' : `${n} visits cancelled`,
        Number(data.totalRefunded) > 0 ? `${money(data.totalRefunded)} is on its way back to you.` : 'No payment was due back.');
      await loadBookings();
      render();
    } catch (err) {
      closeSheet();
      toast('Couldn’t cancel', err.message, true);
      await loadBookings();
      render();
    }
  });
}

/* ---------- Events ---------- */

document.addEventListener('click', async (event) => {
  const el = event.target.closest('[data-action]');
  if (!el) return;
  const a = el.dataset.action;
  const f = S.flow;
  switch (a) {
    case 'back': history.length > 1 ? history.back() : go('#/'); break;
    case 'start': startFlow(el.dataset.service, el.dataset.when || 'LATER'); break;
    case 'flow': {
      const { key, value } = el.dataset;
      f[key] = ['time', 'duration'].includes(key) ? Number(value) : value;
      if (key === 'date' || key === 'when') {
        const minStart = Date.now() + 15 * 60000;
        if (f.time === null || at(f.date, f.time).getTime() < minStart) {
          let m = FIRST_SLOT;
          while (m <= LAST_SLOT - 30 && at(f.date, m).getTime() < minStart) m += 30;
          f.time = m <= LAST_SLOT - 30 ? m : null;
        }
      }
      render();
      break;
    }
    case 'visits': f.visits = Math.min(12, Math.max(2, f.visits + Number(el.dataset.step))); render(); break;
    case 'find': await findMaids(el); break;
    case 'filter': {
      if (el.dataset.key === 'minRating') f.minRating = !f.minRating;
      else f.gender = f.gender === el.dataset.value ? '' : el.dataset.value;
      await findMaids();
      break;
    }
    case 'book': await bookMaid(el.dataset.maid, el); break;
    case 'method': {
      if (S.checkout.method !== el.dataset.value) {
        S.checkout.method = el.dataset.value;
        S.checkout.value = METHODS[el.dataset.value].sample;
        S.checkout.error = null;
        render();
      }
      break;
    }
    case 'pay': await pay(el); break;
    case 'btab': S.bookingsTab = el.dataset.value; render(); break;
    case 'cancel': confirmCancel(S.detailId, [el.dataset.occ], 'SINGLE_OCCURRENCE'); break;
    case 'cancel-all': {
      const b = S.bookings.find((x) => x.id === S.detailId);
      confirmCancel(b.id, upcomingVisits(b).map((o) => o.id), 'ENTIRE_SERIES');
      break;
    }
    case 'do-cancel': await doCancel(el); break;
    case 'close-sheet': closeSheet(); break;
    case 'pick-locality': pickLocality(); break;
    case 'set-locality':
      S.locality = el.dataset.value;
      localStorage.setItem('maid-booking.locality', S.locality);
      closeSheet();
      render();
      break;
    case 'sign-out':
      SignIn.signOut('CUSTOMER');
      S.bookings = [];
      toast('Signed out');
      render();
      break;
    default: break;
  }
});

document.addEventListener('keydown', (event) => {
  const el = event.target.closest?.('[role="radio"][data-action]');
  if (el && (event.key === 'Enter' || event.key === ' ')) { event.preventDefault(); el.click(); }
});

// Clicking the dimmed backdrop closes a sheet.
$('#sheet').addEventListener('click', (event) => { if (event.target === event.currentTarget) closeSheet(); });
window.addEventListener('hashchange', render);

(async function init() {
  try {
    await Promise.all([loadMaids(), loadBookings()]);
  } catch (err) {
    toast('Can’t reach the server', err.message, true);
  }
  S.loaded = true;
  render();
})();
