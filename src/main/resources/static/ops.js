'use strict';

/* Maid booking console: a thin client over /api/v1. The server stays the source of truth;
   the schedule preview and price quote here are hints, and every answer the API gives
   (including 409s and idempotent replays) is shown in the request log. */

const API = '/api/v1';
// Some browsers still report the old alias for India's zone; show the current name.
const BROWSER_ZONE = ({ 'Asia/Calcutta': 'Asia/Kolkata' })[Intl.DateTimeFormat().resolvedOptions().timeZone]
  || Intl.DateTimeFormat().resolvedOptions().timeZone;
const SKILLS = ['CLEANING', 'DEEP_CLEANING', 'COOKING', 'LAUNDRY', 'DISHWASHING', 'BABYSITTING', 'ELDER_CARE'];
const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];
const JS_DAYS = ['SUNDAY', 'MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY'];
const HORIZON_DAYS = 90;
const VISITS_SHOWN = 5;

const OCC_LABEL = { PENDING_PAYMENT: 'Awaiting payment', CONFIRMED: 'Paid', CANCELLED: 'Cancelled' };
const BOOKING_LABEL = { PENDING_PAYMENT: 'Awaiting payment', CONFIRMED: 'Confirmed', CANCELLED: 'Cancelled' };
const PAYMENT_LABEL = { SUCCEEDED: 'Charged', FAILED: 'Declined', REFUNDED: 'Refunded' };
const TYPE_LABEL = { INSTANT: 'Right now', SCHEDULED: 'Once', RECURRING: 'Repeating' };
const METHODS = {
  UPI: { label: 'UPI', field: 'vpa', fieldLabel: 'UPI ID', sample: 'customer@okbank' },
  CARD: { label: 'Card', field: 'cardToken', fieldLabel: 'Card token', sample: 'tok_visa_4242' },
  WALLET: { label: 'Wallet', field: 'walletId', fieldLabel: 'Wallet ID', sample: 'paytm-123' },
};

const SAMPLE_MAIDS = [
  { name: 'Asha', locality: 'Indiranagar', skills: ['CLEANING', 'COOKING'], hourlyRate: 300, gender: 'FEMALE',
    rating: 4.7, timeZone: 'Asia/Kolkata',
    availability: [{ type: 'WEEKLY', days: DAYS.slice(0, 6), from: '08:00', to: '20:00' }] },
  { name: 'Lakshmi', locality: 'Indiranagar', skills: ['CLEANING', 'DEEP_CLEANING', 'LAUNDRY'], hourlyRate: 350,
    gender: 'FEMALE', rating: 4.9, timeZone: 'Asia/Kolkata',
    availability: [{ type: 'WEEKLY', days: DAYS.slice(0, 5), from: '07:00', to: '15:00' }] },
  { name: 'Ravi', locality: 'Koramangala', skills: ['COOKING', 'DISHWASHING'], hourlyRate: 250, gender: 'MALE',
    rating: 4.3, timeZone: 'Asia/Kolkata',
    availability: [{ type: 'WEEKLY', days: DAYS, from: '10:00', to: '22:00' }] },
];

const state = {
  maids: [],
  maidById: new Map(),
  selectedId: null,
  search: null,            // { results, start, end, service }
  weekStart: null,         // 'YYYY-MM-DD' in the selected maid's zone
  maidBookings: [],        // every booking of the selected maid, any customer
  bookings: [],
  payments: new Map(),     // bookingId -> payments
  pay: null,               // open pay form: { bookingId, occurrenceId, method, value, key }
  lastPay: null,           // last successful payment request, for the replay button
  expanded: new Set(),     // bookings showing every visit
  freshBookingId: null,
  log: [],
};

/* ---------- Small helpers ---------- */

const $ = (sel, root = document) => root.querySelector(sel);
const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) =>
  ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const money = (v) => '₹' + Number(v).toLocaleString('en-IN', { maximumFractionDigits: 2 });
const skillName = (s) => s.charAt(0) + s.slice(1).toLowerCase().replace(/_/g, ' ');
const dayName = (d) => d.charAt(0) + d.slice(1, 3).toLowerCase();
const randomKey = () => 'pay-' + Math.random().toString(36).slice(2, 10);
/** The customer this console books as (signed in with their code), by account id; empty when none. */
const customer = () => SignIn.session('CUSTOMER')?.account?.id || '';
const selectedMaid = () => state.maidById.get(state.selectedId);
const hhmm = (t) => String(t).slice(0, 5);
const toMinutes = (t) => { const [h, m] = hhmm(t).split(':').map(Number); return h * 60 + m; };
const fromMinutes = (m) => `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`;

/* ---------- Time zones: a maid's working hours are local times in the maid's own zone ---------- */

function wall(date, zone) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
  }).formatToParts(date);
  const p = Object.fromEntries(parts.map((x) => [x.type, x.value]));
  return {
    date: `${p.year}-${p.month}-${p.day}`,
    minutes: Number(p.hour) * 60 + Number(p.minute),
    utc: Date.UTC(+p.year, +p.month - 1, +p.day, +p.hour, +p.minute, +p.second),
  };
}

/** The instant at which the wall clock in `zone` reads `dateStr timeStr`. */
function zoned(dateStr, timeStr, zone) {
  const [y, mo, d] = dateStr.split('-').map(Number);
  const [h, mi] = timeStr.split(':').map(Number);
  const guess = Date.UTC(y, mo - 1, d, h, mi);
  const offset = (t) => wall(new Date(t), zone).utc - Math.floor(t / 1000) * 1000;
  let t = guess - offset(guess);
  t = guess - offset(t);
  return new Date(t);
}

function addDays(dateStr, n) {
  const [y, m, d] = dateStr.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d + n)).toISOString().slice(0, 10);
}
const weekdayOf = (dateStr) => JS_DAYS[new Date(dateStr + 'T00:00:00Z').getUTCDay()];
const today = (zone) => wall(new Date(), zone).date;
const asUtcDate = (dateStr) => new Date(dateStr + 'T00:00:00Z');
const fmtDay = (dateStr, opts) => new Intl.DateTimeFormat('en-IN', { timeZone: 'UTC', ...opts }).format(asUtcDate(dateStr));
const fmtTime = (iso, zone) => new Intl.DateTimeFormat('en-GB',
  { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: zone }).format(new Date(iso));
const fmtDate = (iso, zone) => new Intl.DateTimeFormat('en-IN',
  { weekday: 'short', day: 'numeric', month: 'short', timeZone: zone }).format(new Date(iso));
const fmtStamp = (iso) => new Intl.DateTimeFormat('en-IN',
  { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(iso));
const fmtRange = (o, zone) => `${fmtDate(o.start, zone)}, ${fmtTime(o.start, zone)}–${fmtTime(o.end, zone)}`;
const zoneOf = (maidId) => state.maidById.get(maidId)?.timeZone ?? BROWSER_ZONE;

/* ---------- API ---------- */

class ApiError extends Error {
  constructor(status, problem) {
    super(problem?.detail || problem?.title || `HTTP ${status}`);
    this.status = status;
    this.problem = problem || {};
  }
}

/*
 * Calls are made as the signed-in admin, except booking, paying and cancelling, which a customer does
 * ([as] 'CUSTOMER'). The log shows the caller's own headers, never the sign-in token.
 */
async function api(method, path, { body, headers = {}, log = true, as = 'ADMIN' } = {}) {
  const started = performance.now();
  const init = { method, headers: { Accept: 'application/json', ...SignIn.header(as), ...headers } };
  if (body !== undefined) {
    init.headers['Content-Type'] = 'application/json';
    init.body = JSON.stringify(body);
  }
  let res;
  try {
    res = await fetch(API + path, init);
  } catch (e) {
    const problem = { title: 'Server unreachable', detail: 'Start the app with ./mvnw spring-boot:run, then reload this page.' };
    if (log) addLog({ method, path, status: 0, ms: 0, headers, body, response: problem });
    throw new ApiError(0, problem);
  }
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  const replayed = res.headers.get('Idempotent-Replayed') === 'true';
  if (log) {
    addLog({ method, path, status: res.status, ms: Math.round(performance.now() - started), headers, body, response: data, replayed });
  }
  if (res.status === 401) {
    SignIn.forget(as);
    syncSessions();
    askSignIn(as);
  }
  if (!res.ok) throw new ApiError(res.status, data);
  return { data, status: res.status, replayed };
}

function problemHtml(err) {
  const p = err.problem || {};
  let html = esc(p.detail || err.message);
  if (Array.isArray(p.errors) && p.errors.length) {
    html += '<ul>' + p.errors.map((e) => `<li>${esc(e.field)}: ${esc(e.message)}</li>`).join('') + '</ul>';
  }
  return html;
}

/* ---------- Toast ---------- */

let toastTimer;
function toast(title, detailHtml = '', isError = false) {
  const el = $('#toast');
  el.innerHTML = `<b>${esc(title)}</b>${detailHtml}`;
  el.classList.toggle('is-error', isError);
  el.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { el.hidden = true; }, isError ? 9000 : 5000);
}
const toastError = (err, title) => toast(title || err.problem?.title || 'Request failed', problemHtml(err), true);

async function busy(button, work) {
  if (button) button.disabled = true;
  try { return await work(); } finally { if (button) button.disabled = false; }
}

/* ---------- Request log ---------- */

function addLog(entry) {
  state.log.unshift({ ...entry, at: new Date() });
  state.log.length = Math.min(state.log.length, 80);
  renderLog();
}

function renderLog() {
  $('#log-count').textContent = state.log.length || '';
  $('#log').innerHTML = state.log.map((e) => {
    const tone = e.status >= 200 && e.status < 300 ? 'ok' : e.status === 409 || e.status === 404 ? 'warn' : 'bad';
    const note = e.replayed ? 'Replayed, no new charge'
      : e.status >= 400 || e.status === 0 ? (e.response?.title || '') : '';
    const req = [
      `${e.method} ${API}${e.path}`,
      ...Object.entries(e.headers || {}).map(([k, v]) => `${k}: ${v}`),
      e.body !== undefined ? '\n' + JSON.stringify(e.body, null, 2) : '',
    ].join('\n');
    const resp = `HTTP ${e.status}${e.replayed ? '\nIdempotent-Replayed: true' : ''}\n\n`
      + (typeof e.response === 'string' ? e.response : JSON.stringify(e.response, null, 2) ?? '');
    return `<li class="${tone}"><details><summary>
        <span class="code">${e.status || '—'}</span><span class="verb">${e.method}</span>
        <span class="path">${esc(e.path)}</span><span class="note">${esc(note)}</span><span class="ms">${e.ms} ms</span>
      </summary><pre>${esc(req)}\n\n${esc(resp)}</pre></details></li>`;
  }).join('');
}

/* ---------- Maids ---------- */

async function loadMaids() {
  const { data } = await api('GET', '/maids');
  state.maids = data;
  state.maidById = new Map(data.map((m) => [m.id, m]));
  $('#localities').innerHTML = [...new Set(data.map((m) => m.locality))].map((l) => `<option value="${esc(l)}">`).join('');
  renderRoster();
}

function renderRoster() {
  const items = state.search
    ? state.search.results.map((r) => ({ maid: r.maid, quote: r.quotedPrice }))
    : state.maids.map((maid) => ({ maid }));
  $('#roster-empty').hidden = state.maids.length > 0 || !!state.search;
  $('[data-action="clear-search"]').hidden = !state.search;

  const note = $('#roster-note');
  if (state.search) {
    const { results, start, end, service } = state.search;
    const when = `${fmtDate(start, BROWSER_ZONE)}, ${fmtTime(start, BROWSER_ZONE)}–${fmtTime(end, BROWSER_ZONE)}`;
    note.textContent = results.length
      ? `${results.length} free for ${skillName(service).toLowerCase()} on ${when}. Best rated first.`
      : `Nobody matching is free for ${skillName(service).toLowerCase()} on ${when}. Try another time, locality or filter.`;
  } else {
    note.textContent = state.maids.length ? `${state.maids.length} on the books` : '';
  }

  $('#maid-list').innerHTML = items.map(({ maid, quote }) => `
    <li><button type="button" class="maid" data-action="select-maid" data-id="${esc(maid.id)}"
        aria-current="${maid.id === state.selectedId}">
      <span class="maid-name">${esc(maid.name)}</span>
      <span class="maid-rate">${money(maid.hourlyRate)}/h</span>
      <span class="maid-sub">${esc(maid.locality)}, rated ${maid.rating.toFixed(1)}</span>
      ${quote !== undefined ? `<span class="maid-quote">${money(quote)} for the slot</span>` : ''}
      <span class="maid-skills">${maid.skills.map(skillName).join(', ')}</span>
    </button></li>`).join('');
}

async function selectMaid(id, { from } = {}) {
  state.selectedId = id;
  const maid = selectedMaid();
  const zone = maid.timeZone;
  renderRoster();
  $('#detail-empty').hidden = true;
  $('#detail-body').hidden = false;
  $('#maid-name').textContent = maid.name;
  const days = maid.availability.filter((w) => w.type === 'WEEKLY')
    .map((w) => `${daysText(w.days)} ${hhmm(w.from)}–${hhmm(w.to)}`).join('; ');
  $('#maid-facts').innerHTML = [
    `<span><b>${money(maid.hourlyRate)}</b> an hour</span>`,
    `<span>Rated <b>${maid.rating.toFixed(1)}</b></span>`,
    `<span>${esc(maid.locality)}</span>`,
    `<span>${maid.skills.map(skillName).join(', ')}</span>`,
    days ? `<span>Works ${esc(days)}</span>` : '',
  ].join('');
  $$('[data-maid-zone]').forEach((el) => { el.textContent = zone; });

  const options = maid.skills.map((s) => `<option value="${s}">${skillName(s)}</option>`).join('');
  $$('[data-maid-skills]').forEach((sel) => {
    const keep = from?.service || sel.value;
    sel.innerHTML = options;
    if (maid.skills.includes(keep)) sel.value = keep;
  });

  const form = $('#book').elements;
  if (from) {
    const s = wall(new Date(from.start), zone);
    const e = wall(new Date(from.end), zone);
    form.date.value = s.date;
    form.from.value = fromMinutes(s.minutes);
    form.to.value = fromMinutes(e.minutes);
    if (form.type.value === 'INSTANT') form.type.value = 'SCHEDULED';
  } else if (!form.date.value || !workingBands(maid, form.date.value).length) {
    // Default to 10:00–12:00 on the maid's next working day, or tomorrow if no weekly hours.
    let date = addDays(today(zone), 1);
    for (let i = 0; i < 7 && !workingBands(maid, date).length; i++) date = addDays(date, 1);
    if (!workingBands(maid, date).length) date = addDays(today(zone), 1);
    form.date.value = date;
    form.from.value = '10:00';
    form.to.value = '12:00';
  }
  const t = today(zone);
  const formDate = form.date.value;
  state.weekStart = formDate && formDate > addDays(t, 6) ? formDate : t;

  syncBookForm();
  await loadMaidBookings();
}

function daysText(days) {
  const idx = days.map((d) => DAYS.indexOf(d)).sort((a, b) => a - b);
  const contiguous = idx.every((v, i) => i === 0 || v === idx[i - 1] + 1);
  if (idx.length === 7) return 'every day';
  if (contiguous && idx.length > 2) return `${dayName(DAYS[idx[0]])}–${dayName(DAYS[idx[idx.length - 1]])}`;
  return idx.map((i) => dayName(DAYS[i])).join(', ');
}

async function loadMaidBookings() {
  if (!state.selectedId) return;
  const { data } = await api('GET', `/bookings?maidId=${encodeURIComponent(state.selectedId)}`, { log: false });
  state.maidBookings = data;
  renderSchedule();
  updateQuote();
}

/* ---------- The week ---------- */

function workingBands(maid, dateStr) {
  const bands = [];
  for (const w of maid.availability) {
    if (w.type === 'WEEKLY' && w.days.includes(weekdayOf(dateStr))) {
      bands.push([toMinutes(w.from), toMinutes(w.to)]);
    } else if (w.type === 'ONE_OFF') {
      const s = wall(new Date(w.start), maid.timeZone);
      const e = wall(new Date(w.end), maid.timeZone);
      if (s.date <= dateStr && e.date >= dateStr) {
        bands.push([s.date === dateStr ? s.minutes : 0, e.date === dateStr ? e.minutes : 24 * 60]);
      }
    }
  }
  return bands;
}

function hourRange(maid) {
  let lo = 24 * 60, hi = 0;
  for (let i = 0; i < 7; i++) {
    for (const [a, b] of workingBands(maid, addDays(state.weekStart, i))) { lo = Math.min(lo, a); hi = Math.max(hi, b); }
  }
  if (lo >= hi) { lo = 8 * 60; hi = 20 * 60; }
  return [Math.max(0, Math.floor(lo / 60) - 1), Math.min(24, Math.ceil(hi / 60) + 1)];
}

/** Visits of the selected maid that still hold the slot, as [{occ, booking}]. */
function activeVisits() {
  return state.maidBookings.flatMap((b) => b.occurrences
    .filter((o) => o.status !== 'CANCELLED')
    .map((o) => ({ occ: o, booking: b })));
}

function renderSchedule() {
  const maid = selectedMaid();
  if (!maid) return;
  const zone = maid.timeZone;
  const [startH, endH] = hourRange(maid);
  const span = (endH - startH) * 60;
  const pct = (m) => `${((m - startH * 60) / span) * 100}%`;
  const width = (a, b) => `${((b - a) / span) * 100}%`;
  const t = today(zone);
  const end = addDays(state.weekStart, 6);

  $('#week-label').textContent = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' })
    .formatRange(asUtcDate(state.weekStart), asUtcDate(end));

  const step = endH - startH > 12 ? 2 : 1;
  let axis = '<div></div><div class="axis" aria-hidden="true">';
  for (let h = startH + (startH % step); h <= endH; h += step) {
    if (h === startH || h === endH) continue;
    axis += `<span style="left:${pct(h * 60)}">${String(h).padStart(2, '0')}:00</span>`;
  }
  axis += '</div>';

  const visits = activeVisits();
  const preview = previewSlots();
  const rows = [];
  for (let i = 0; i < 7; i++) {
    const date = addDays(state.weekStart, i);
    const bands = workingBands(maid, date);
    let inner = bands.map(([a, b]) => `<div class="band" style="left:${pct(a)};width:${width(a, b)}"></div>`).join('');
    if (!bands.length) inner += '<span class="off">Not working</span>';

    for (const { occ, booking } of visits) {
      const s = wall(new Date(occ.start), zone);
      const e = wall(new Date(occ.end), zone);
      if (s.date !== date) continue;
      const to = e.date === date ? e.minutes : 24 * 60;
      const paid = occ.status === 'CONFIRMED';
      const label = `${fmtTime(occ.start, zone)}–${fmtTime(occ.end, zone)}`;
      const title = `${skillName(booking.service)} for ${booking.customerId}, ${label}, ${OCC_LABEL[occ.status].toLowerCase()}`;
      inner += `<button type="button" class="block ${paid ? 'is-paid' : 'is-held'}" data-action="goto-booking"
        data-booking="${esc(booking.id)}" style="left:${pct(s.minutes)};width:${width(s.minutes, to)}"
        title="${esc(title)}" aria-label="${esc(title)}"><span>${esc(booking.customerId)}</span></button>`;
    }
    for (const slot of preview.slots) {
      const s = wall(slot.start, zone);
      const e = wall(slot.end, zone);
      if (s.date !== date) continue;
      const to = e.date === date ? e.minutes : 24 * 60;
      inner += `<div class="preview ${slot.problem ? 'is-clash' : ''}" style="left:${pct(s.minutes)};width:${width(s.minutes, to)}"></div>`;
    }
    const isToday = date === t;
    rows.push(`<div class="day-label ${isToday ? 'is-today' : ''}">${isToday ? 'Today' : fmtDay(date, { weekday: 'short' })}
        <small>${fmtDay(date, { day: 'numeric', month: 'short' })}</small></div>
      <div class="track ${date < t ? 'is-past' : ''}" data-action="pick-slot" data-date="${date}"
        style="--hour:${100 / (endH - startH)}%" data-start="${startH}" data-end="${endH}"
        title="Click to book from this time">${inner}</div>`);
  }
  $('#schedule').innerHTML = axis + rows.join('');
}

function pickSlot(track, event) {
  const rect = track.getBoundingClientRect();
  const startH = Number(track.dataset.start);
  const endH = Number(track.dataset.end);
  const minute = startH * 60 + ((event.clientX - rect.left) / rect.width) * (endH - startH) * 60;
  const from = Math.max(0, Math.min(23 * 60 + 30, Math.floor(minute / 30) * 30));
  const form = $('#book').elements;
  if (form.type.value === 'INSTANT') form.type.value = 'SCHEDULED';
  form.date.value = track.dataset.date;
  form.from.value = fromMinutes(from);
  form.to.value = fromMinutes(Math.min(24 * 60 - 15, from + 120));
  syncBookForm();
  $('#book').querySelector('button[type="submit"]').focus({ preventScroll: true });
}

/* ---------- Booking form ---------- */

function syncBookForm() {
  const form = $('#book');
  const type = form.elements.type.value;
  $$('[data-when]', form).forEach((el) => { el.hidden = !el.dataset.when.split(' ').includes(type); });
  const ends = form.elements.ends.value;
  $$('[data-ends]', form).forEach((el) => { el.hidden = el.dataset.ends !== ends; });
  renderSchedule();
  updateQuote();
}

/** The visits the form describes, each flagged if it clashes or falls outside working hours. */
function previewSlots() {
  const maid = selectedMaid();
  const f = $('#book').elements;
  const type = f.type.value;
  if (!maid) return { slots: [] };
  const zone = maid.timeZone;
  let slots = [];
  if (type === 'INSTANT') {
    const start = new Date();
    slots = [{ start, end: new Date(start.getTime() + Number(f.duration.value) * 60000) }];
  } else {
    if (!f.date.value || !f.from.value || !f.to.value) return { slots: [], error: 'Pick a date and times.' };
    if (toMinutes(f.to.value) <= toMinutes(f.from.value)) return { slots: [], error: 'The end time must be after the start.' };
    let dates = [f.date.value];
    if (type === 'RECURRING') {
      const step = f.frequency.value === 'DAILY' ? 1 : 7;
      const last = f.ends.value === 'until' ? f.until.value
        : f.ends.value === 'horizon' ? addDays(today(zone), HORIZON_DAYS) : null;
      const count = f.ends.value === 'count' ? Math.max(1, Number(f.count.value) || 1) : Infinity;
      if (f.ends.value === 'until' && !last) return { slots: [], error: 'Pick the last date.' };
      dates = [];
      for (let d = f.date.value; dates.length < count && (!last || d <= last) && dates.length < 400; d = addDays(d, step)) {
        dates.push(d);
      }
    }
    slots = dates.map((d) => ({ start: zoned(d, f.from.value, zone), end: zoned(d, f.to.value, zone) }));
  }
  const visits = activeVisits();
  for (const slot of slots) {
    const s = wall(slot.start, zone);
    const e = wall(slot.end, zone);
    const inHours = s.date === e.date
      && workingBands(maid, s.date).some(([a, b]) => a <= s.minutes && e.minutes <= b);
    const clash = visits.some(({ occ }) => new Date(occ.start) < slot.end && slot.start < new Date(occ.end));
    slot.problem = clash ? 'clash' : inHours ? null : 'hours';
  }
  return { slots };
}

function updateQuote() {
  const maid = selectedMaid();
  const el = $('#book-quote');
  if (!maid) return;
  const { slots, error } = previewSlots();
  el.classList.toggle('is-clash', !!error || slots.some((s) => s.problem));
  if (error) { el.textContent = error; return; }
  const hours = slots.reduce((sum, s) => sum + (s.end - s.start) / 3600000, 0);
  const total = Math.round(hours * maid.hourlyRate * 100) / 100;
  const clash = slots.find((s) => s.problem === 'clash');
  const off = slots.find((s) => s.problem === 'hours');
  const zone = maid.timeZone;
  if (clash) {
    el.textContent = `Clashes with an existing booking on ${fmtDate(clash.start, zone)}. The server will refuse it with a 409.`;
  } else if (off) {
    el.textContent = `${fmtDate(off.start, zone)}, ${fmtTime(off.start, zone)} is outside working hours. The server will refuse it with a 409.`;
  } else if (slots.length === 1) {
    el.innerHTML = `<b>${money(total)}</b> for ${formatHours(hours)}`;
  } else {
    el.innerHTML = `<b>${money(total)}</b> for ${slots.length} visits, last on ${esc(fmtDate(slots[slots.length - 1].start, zone))}. Each visit is paid separately.`;
  }
}

const formatHours = (h) => (h === 1 ? '1 hour' : `${Number(h.toFixed(2))} hours`);

async function submitBooking(event) {
  event.preventDefault();
  const maid = selectedMaid();
  const f = event.target.elements;
  const type = f.type.value;
  const body = { maidId: maid.id, customerId: customer(), type };
  if (type === 'INSTANT') {
    body.service = f.instantService.value;
    body.durationMinutes = Number(f.duration.value);
  } else {
    const { error } = previewSlots();
    if (error) { toast('Check the booking', esc(error), true); return; }
    body.service = f.service.value;
    body.start = zoned(f.date.value, f.from.value, maid.timeZone).toISOString();
    body.end = zoned(f.date.value, f.to.value, maid.timeZone).toISOString();
    if (type === 'RECURRING') {
      body.recurrence = { frequency: f.frequency.value };
      if (f.ends.value === 'count') body.recurrence.count = Number(f.count.value);
      if (f.ends.value === 'until') body.recurrence.until = f.until.value;
    }
  }
  await busy(event.submitter, async () => {
    try {
      const { data } = await api('POST', '/bookings', { body, as: 'CUSTOMER' });
      const n = data.occurrences.length;
      toast('Booked', `${n === 1 ? 'One visit' : `${n} visits`} with ${esc(maid.name)}, ${money(data.activeTotal)} awaiting payment.`);
      state.freshBookingId = data.id;
      await Promise.all([loadMaidBookings(), loadBookings()]);
      document.getElementById(`b-${data.id}`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    } catch (err) {
      if (err.problem?.unavailableSlots) {
        const slots = err.problem.unavailableSlots.slice(0, 4).map((s) => `<li>${esc(slotText(s, maid.timeZone))}</li>`).join('');
        toast('That time is taken', `${esc(maid.name)} is busy or off work for:<ul>${slots}</ul>`, true);
      } else {
        toastError(err);
      }
    }
  });
}

/** "[2027-01-05T05:30:00Z, 2027-01-05T07:30:00Z)" → "Tue, 5 Jan, 11:00–13:00" in the maid's zone. */
function slotText(raw, zone) {
  const m = String(raw).match(/\[(.+?),\s*(.+?)\)/);
  return m ? fmtRange({ start: m[1], end: m[2] }, zone) : raw;
}

/* ---------- Search ---------- */

async function submitSearch(event) {
  event.preventDefault();
  const f = event.target.elements;
  if (!f.locality.value.trim() || !f.date.value || !f.from.value || !f.to.value) {
    toast('Fill in the search', 'Locality, date and both times are needed.', true);
    return;
  }
  const start = zoned(f.date.value, f.from.value, BROWSER_ZONE);
  const end = zoned(f.date.value, f.to.value, BROWSER_ZONE);
  const params = new URLSearchParams({
    locality: f.locality.value.trim(), service: f.service.value,
    start: start.toISOString(), end: end.toISOString(),
  });
  if (f.minRating.value) params.set('minRating', f.minRating.value);
  if (f.maxPrice.value) params.set('maxPrice', f.maxPrice.value);
  if (f.gender.value) params.set('gender', f.gender.value);
  await busy(event.submitter, async () => {
    try {
      const { data } = await api('GET', `/maids/search?${params}`);
      state.search = { results: data, start: start.toISOString(), end: end.toISOString(), service: f.service.value };
      renderRoster();
    } catch (err) { toastError(err); }
  });
}

/* ---------- Bookings ---------- */

async function loadBookings() {
  const query = $('#only-mine').checked ? `?customerId=${encodeURIComponent(customer())}` : '';
  const { data } = await api('GET', `/bookings${query}`, { log: false });
  const payments = await Promise.all(data.map((b) =>
    api('GET', `/bookings/${b.id}/payments`, { log: false }).then((r) => r.data).catch(() => [])));
  state.bookings = data;
  data.forEach((b, i) => state.payments.set(b.id, payments[i]));
  renderBookings();
}

function renderBookings() {
  const list = $('#booking-list');
  if (!state.bookings.length) {
    list.innerHTML = `<div class="empty"><p>${$('#only-mine').checked
      ? `No bookings for ${esc(customer())} yet. Pick a maid and book a time.`
      : 'No bookings yet. Pick a maid and book a time.'}</p></div>`;
    return;
  }
  const now = Date.now();
  list.innerHTML = state.bookings.map((b) => {
    const maid = state.maidById.get(b.maidId);
    const zone = zoneOf(b.maidId);
    const all = b.occurrences;
    const shown = state.expanded.has(b.id) ? all : all.slice(0, VISITS_SHOWN);
    const upcoming = all.filter((o) => o.status !== 'CANCELLED' && new Date(o.end) > now);
    const payments = state.payments.get(b.id) || [];

    const rows = shown.map((o) => {
      const ended = new Date(o.end) <= now;
      const actions = [
        o.status === 'PENDING_PAYMENT'
          ? `<button type="button" class="btn btn-small" data-action="open-pay" data-booking="${b.id}" data-occ="${o.id}">Pay</button>` : '',
        o.status !== 'CANCELLED' && !ended
          ? `<button type="button" class="btn btn-danger btn-small" data-action="cancel-one" data-booking="${b.id}" data-occ="${o.id}">Cancel</button>` : '',
        o.status !== 'CANCELLED' && ended ? '<span class="fine">Done</span>' : '',
      ].join('');
      const payOpen = state.pay && state.pay.occurrenceId === o.id;
      return `<tr class="${o.status === 'CANCELLED' ? 'is-cancelled' : ''}">
          <td class="when">${esc(fmtRange(o, zone))}</td>
          <td class="num">${money(o.price)}</td>
          <td><span class="pill st-${o.status}">${OCC_LABEL[o.status]}</span></td>
          <td class="actions">${actions}</td>
        </tr>${payOpen ? payRow(o) : ''}`;
    }).join('');

    const more = all.length > VISITS_SHOWN
      ? `<button type="button" class="btn btn-quiet btn-small more" data-action="toggle-visits" data-booking="${b.id}">
          ${state.expanded.has(b.id) ? 'Show fewer visits' : `Show all ${all.length} visits`}</button>` : '';

    const payRows = payments.map((p) => {
      const detail = p.status === 'FAILED' ? esc(p.failureReason || '')
        : p.status === 'REFUNDED' ? `${money(p.refundedAmount)} back${Number(p.refundedAmount) < Number(p.amount) ? ` of ${money(p.amount)}` : ''}` : '';
      const visit = all.find((o) => o.id === p.occurrenceId);
      return `<tr>
          <td>${esc(METHODS[p.method]?.label || p.method)}${all.length > 1 && visit ? `, ${esc(fmtDate(visit.start, zone))}` : ''}</td>
          <td class="num">${money(p.amount)}</td>
          <td><span class="pill st-${p.status}">${PAYMENT_LABEL[p.status]}</span> <span class="fine">${detail}</span></td>
          <td class="actions fine">${esc(fmtStamp(p.createdAt))}</td>
        </tr>`;
    }).join('');

    const replay = state.lastPay && state.lastPay.bookingId === b.id ? `
      <div class="replay">
        <span>Paid with key <code>${esc(state.lastPay.key)}</code>. Sending the same request again returns this payment and charges nothing.</span>
        <button type="button" class="btn btn-small" data-action="replay-pay">Send it again</button>
      </div>` : '';

    return `<article class="booking st-${b.status} ${b.id === state.freshBookingId ? 'is-new' : ''}" id="b-${b.id}">
        <header class="booking-head">
          <div>
            <h3>${esc(skillName(b.service))} with ${esc(maid?.name || 'unknown maid')}</h3>
            <p class="booking-meta"><span>${TYPE_LABEL[b.type]}</span><span>For ${esc(b.customerId)}</span>
              <span>Booked ${esc(fmtStamp(b.createdAt))}</span></p>
          </div>
          <div class="booking-side">
            <span class="pill st-${b.status}">${BOOKING_LABEL[b.status]}</span>
            <span class="booking-total">${money(b.activeTotal)} <small>${all.length > 1 ? 'for live visits' : ''}</small></span>
          </div>
        </header>
        <table class="visits">
          <thead><tr><th>Visit</th><th class="num">Price</th><th>Status</th><th class="actions"><span class="visually-hidden">Actions</span></th></tr></thead>
          <tbody>${rows}</tbody>
        </table>
        ${more}
        ${payRows ? `<p class="subhead">Payments</p><table class="payments"><tbody>${payRows}</tbody></table>` : ''}
        ${replay}
        ${all.length > 1 && upcoming.length > 1
          ? `<div class="booking-foot"><button type="button" class="btn btn-danger btn-small" data-action="cancel-series" data-booking="${b.id}">
              Cancel all ${upcoming.length} upcoming visits</button></div>` : ''}
      </article>`;
  }).join('');
  state.freshBookingId = null;
}

function payRow(occ) {
  const p = state.pay;
  const m = METHODS[p.method];
  return `<tr class="pay-row"><td colspan="4">
    <form class="pay-form" data-pay-form novalidate>
      <div class="segmented methods" role="radiogroup" aria-label="Payment method">
        ${Object.entries(METHODS).map(([k, v]) => `<label><input type="radio" name="method" value="${k}" ${k === p.method ? 'checked' : ''}><span>${v.label}</span></label>`).join('')}
      </div>
      <label><span data-field-label>${m.fieldLabel}</span><input name="value" value="${esc(p.value)}" spellcheck="false" autocomplete="off"></label>
      <label>Idempotency key<input name="key" value="${esc(p.key)}" spellcheck="false" autocomplete="off"></label>
      <div class="row">
        <button type="submit" class="btn btn-primary">Pay ${money(occ.price)}</button>
        <button type="button" class="btn btn-quiet" data-action="close-pay">Close</button>
      </div>
      <p class="fine">Put “decline” in the ${m.fieldLabel.toLowerCase()} to see a declined payment. The same key never charges twice.</p>
    </form></td></tr>`;
}

async function submitPay(form, submitter) {
  const p = state.pay;
  const m = METHODS[p.method];
  p.value = form.elements.value.value.trim();
  p.key = form.elements.key.value.trim();
  const body = { occurrenceId: p.occurrenceId, method: p.method, details: { [m.field]: p.value } };
  await busy(submitter, async () => {
    try {
      const { data, replayed } = await api('POST', `/bookings/${p.bookingId}/payments`,
        { body, headers: { 'Idempotency-Key': p.key }, as: 'CUSTOMER' });
      if (data.status === 'FAILED') {
        toast('Payment declined', `${esc(data.failureReason)}. That key is now used up, so a new one has been filled in.`, true);
        p.key = randomKey();
      } else {
        toast(replayed ? 'Already paid with this key' : 'Paid',
          replayed ? 'The first payment came back; nothing was charged again.' : `${money(data.amount)} by ${m.label}.`);
        state.lastPay = { bookingId: p.bookingId, body, key: p.key };
        state.pay = null;
      }
    } catch (err) { toastError(err); }
    await Promise.all([loadBookings(), loadMaidBookings()]);
  });
}

async function replayPay(button) {
  const last = state.lastPay;
  await busy(button, async () => {
    try {
      const { data, status, replayed } = await api('POST', `/bookings/${last.bookingId}/payments`,
        { body: last.body, headers: { 'Idempotency-Key': last.key }, as: 'CUSTOMER' });
      toast(replayed ? `Same payment returned (HTTP ${status})` : 'Paid',
        replayed ? `Payment ${esc(data.id.slice(0, 8))}… came back with Idempotent-Replayed: true. Nothing was charged.` : '');
    } catch (err) { toastError(err); }
    await loadBookings();
  });
}

const RULES = {
  FULL_REFUND: 'full refund, 24 hours’ notice or more',
  NO_REFUND_LATE_CANCELLATION: 'no refund, less than 2 hours’ notice',
  NOT_PAID: 'nothing to refund, it wasn’t paid',
};
const ruleText = (rule) => RULES[rule]
  || (rule.startsWith('PARTIAL_REFUND_') ? `${rule.match(/\d+/)?.[0]}% refund, 2 to 24 hours’ notice` : rule);

async function cancel(bookingId, body, button) {
  await busy(button, async () => {
    try {
      const { data } = await api('POST', `/bookings/${bookingId}/cancellations`, { body, as: 'CUSTOMER' });
      const n = data.refunds.length;
      const rules = [...new Set(data.refunds.map((r) => ruleText(r.rule)))].join('; ');
      toast(n === 1 ? 'Visit cancelled' : `${n} visits cancelled`,
        `${Number(data.totalRefunded) > 0 ? `${money(data.totalRefunded)} refunded` : 'No money back'}: ${esc(rules)}. The time is free again.`);
      if (state.pay?.bookingId === bookingId) state.pay = null;
    } catch (err) { toastError(err); }
    await Promise.all([loadBookings(), loadMaidBookings()]);
  });
}

/* ---------- Onboarding ---------- */

function openOnboard() {
  const form = $('#onboard-form');
  form.reset();
  $('#onboard-error').hidden = true;
  $('#onboard').showModal();
  form.elements.name.focus();
}

async function submitOnboard(event) {
  event.preventDefault();
  const f = event.target.elements;
  const body = {
    name: f.name.value.trim(),
    locality: f.locality.value.trim(),
    skills: $$('input[name="skills"]:checked', event.target).map((i) => i.value),
    hourlyRate: Number(f.hourlyRate.value),
    rating: Number(f.rating.value),
    gender: f.gender.value,
    timeZone: f.timeZone.value,
    availability: [{
      type: 'WEEKLY',
      days: $$('input[name="days"]:checked', event.target).map((i) => i.value),
      from: f.from.value, to: f.to.value,
    }],
  };
  const errorBox = $('#onboard-error');
  await busy(event.submitter, async () => {
    try {
      const { data } = await api('POST', '/maids', { body });
      $('#onboard').close();
      toast('Onboarded', `${esc(data.name)} can now be found and booked.`);
      await loadMaids();
      await selectMaid(data.id);
    } catch (err) {
      errorBox.innerHTML = `<b>${esc(err.problem?.title || 'Could not onboard')}</b><br>${problemHtml(err)}`;
      errorBox.hidden = false;
    }
  });
}

async function seed(button) {
  await busy(button, async () => {
    try {
      for (const maid of SAMPLE_MAIDS) await api('POST', '/maids', { body: maid });
      await loadMaids();
      toast('Sample maids added', 'Asha and Lakshmi in Indiranagar, Ravi in Koramangala.');
      const f = $('#search').elements;
      if (!f.locality.value) f.locality.value = 'Indiranagar';
      await selectMaid(state.maids.find((m) => m.name === 'Asha')?.id ?? state.maids[0].id);
    } catch (err) { toastError(err); }
  });
}

/* ---------- Wiring ---------- */

document.addEventListener('click', async (event) => {
  const el = event.target.closest('[data-action]');
  if (!el) return;
  const { action } = el.dataset;
  switch (action) {
    case 'select-maid': {
      const from = state.search ? { start: state.search.start, end: state.search.end, service: state.search.service } : undefined;
      await selectMaid(el.dataset.id, { from });
      if (window.matchMedia('(max-width: 960px)').matches) $('#detail').scrollIntoView({ behavior: 'smooth' });
      break;
    }
    case 'clear-search': state.search = null; renderRoster(); break;
    case 'open-onboard': openOnboard(); break;
    case 'close-onboard': $('#onboard').close(); break;
    case 'seed': await seed(el); break;
    case 'week': {
      const zone = selectedMaid().timeZone;
      const step = Number(el.dataset.step);
      state.weekStart = step === 0 ? today(zone) : addDays(state.weekStart, step);
      renderSchedule();
      break;
    }
    case 'pick-slot':
      if (event.target.closest('.block')) return;
      pickSlot(el, event);
      break;
    case 'goto-booking': {
      const card = document.getElementById(`b-${el.dataset.booking}`);
      if (card) {
        card.scrollIntoView({ behavior: 'smooth', block: 'center' });
        card.classList.remove('is-new'); void card.offsetWidth; card.classList.add('is-new');
      } else {
        toast('Booked by another customer', 'Untick “Only … ’s” under Bookings to see every booking.');
      }
      break;
    }
    case 'refresh': await Promise.all([loadMaids(), loadBookings(), loadMaidBookings()]); break;
    case 'toggle-visits': {
      const id = el.dataset.booking;
      if (state.expanded.has(id)) state.expanded.delete(id); else state.expanded.add(id);
      renderBookings();
      break;
    }
    case 'open-pay': {
      const visit = state.bookings.find((b) => b.id === el.dataset.booking)?.occurrences.findIndex((o) => o.id === el.dataset.occ);
      if (visit >= VISITS_SHOWN) state.expanded.add(el.dataset.booking);
      state.pay = { bookingId: el.dataset.booking, occurrenceId: el.dataset.occ, method: 'UPI', value: METHODS.UPI.sample, key: randomKey() };
      renderBookings();
      $('[data-pay-form] input[name="value"]')?.focus();
      break;
    }
    case 'close-pay': state.pay = null; renderBookings(); break;
    case 'replay-pay': await replayPay(el); break;
    case 'cancel-one':
      await cancel(el.dataset.booking, { scope: 'SINGLE_OCCURRENCE', occurrenceId: el.dataset.occ }, el);
      break;
    case 'cancel-series':
      if (confirm('Cancel every upcoming visit in this booking? Refunds follow the notice given for each visit.')) {
        await cancel(el.dataset.booking, { scope: 'ENTIRE_SERIES' }, el);
      }
      break;
    default: break;
  }
});

document.addEventListener('change', (event) => {
  const radio = event.target.closest('[data-pay-form] input[name="method"]');
  if (radio && state.pay) {
    const m = METHODS[radio.value];
    const form = radio.form;
    const input = form.elements.value;
    if (Object.values(METHODS).some((x) => x.sample === input.value) || !input.value) input.value = m.sample;
    state.pay.method = radio.value;
    state.pay.value = input.value;
    $('[data-field-label]', form).textContent = m.fieldLabel;
  }
});

document.addEventListener('submit', (event) => {
  if (event.target.matches('[data-pay-form]')) {
    event.preventDefault();
    submitPay(event.target, event.submitter);
  }
});

function init() {
  const skillOptions = SKILLS.map((s) => `<option value="${s}">${skillName(s)}</option>`).join('');
  $$('[data-skill-options]').forEach((sel) => { sel.innerHTML = skillOptions; });
  $('[data-skill-checks]').innerHTML = SKILLS.map((s) =>
    `<label class="chip"><input type="checkbox" name="skills" value="${s}" ${s === 'CLEANING' ? 'checked' : ''}>${skillName(s)}</label>`).join('');
  $('[data-day-checks]').innerHTML = DAYS.map((d, i) =>
    `<label class="chip"><input type="checkbox" name="days" value="${d}" ${i < 6 ? 'checked' : ''}>${dayName(d)}</label>`).join('');
  $$('[data-browser-zone]').forEach((el) => { el.textContent = BROWSER_ZONE; });

  // Who the console acts as: the header buttons sign each role in or out.
  syncSessions();
  $$('[data-signin-role]').forEach((button) => button.addEventListener('click', () => {
    const role = button.dataset.signinRole;
    if (!SignIn.session(role)) return askSignIn(role, () => loadBookings());
    SignIn.signOut(role);
    syncSessions();
    toast(role === 'ADMIN' ? 'Admin signed out' : 'Customer signed out');
    if (role === 'ADMIN') askSignIn('ADMIN', () => loadBookings());
  }));
  $('#only-mine').addEventListener('change', () => loadBookings());

  const search = $('#search').elements;
  search.date.value = addDays(today(BROWSER_ZONE), 1);
  search.from.value = '10:00';
  search.to.value = '12:00';
  $('#search').addEventListener('submit', submitSearch);

  const book = $('#book');
  book.addEventListener('submit', submitBooking);
  book.addEventListener('input', syncBookForm);
  book.addEventListener('change', syncBookForm);
  $('#onboard-form').addEventListener('submit', submitOnboard);

  const load = () => Promise.all([loadMaids(), loadBookings()]).catch((err) => toastError(err, 'Could not load data'));
  if (SignIn.session('ADMIN')) load();
  else askSignIn('ADMIN', load);
}

/* ---------- Sign-in ---------- */

const ROLE_WORDS = { ADMIN: 'an admin', CUSTOMER: 'a customer' };
const ROLE_LEDE = {
  ADMIN: 'Admins onboard professionals and see every booking. In development the code is 123456; admin numbers come from auth.admin-mobiles.',
  CUSTOMER: 'Booking, paying and cancelling are done as a customer, with their own code. In development the code is 123456.',
};

/** Shows who the console is signed in as, in the header and the bookings filter. */
function syncSessions() {
  const c = SignIn.session('CUSTOMER');
  const a = SignIn.session('ADMIN');
  const who = c ? `+91 ${c.account.mobile}` : '';
  $('#customer').textContent = c ? `${who} (sign out)` : 'Sign in a customer';
  $('#admin').textContent = a ? 'Admin (sign out)' : 'Sign in as admin';
  $$('[data-customer-name]').forEach((el) => { el.textContent = who || 'the customer'; });
  $('#only-mine').disabled = !c;
  if (!c) $('#only-mine').checked = false;
}

/** Asks for a sign-in as [role] in a panel; [then] runs once signed in. One panel at a time. */
function askSignIn(role, then = () => {}) {
  if ($('.signin-panel')) return;
  const panel = document.createElement('dialog');
  panel.className = 'signin-panel';
  panel.setAttribute('aria-labelledby', 'signin-title');
  panel.innerHTML = `<h2 id="signin-title">Sign in as ${ROLE_WORDS[role]}</h2>`;
  panel.append(SignIn.form(role, {
    lede: ROLE_LEDE[role],
    onDone: () => { panel.close(); syncSessions(); then(); },
  }));
  panel.addEventListener('close', () => panel.remove());
  document.body.append(panel);
  panel.showModal();
}

init();
