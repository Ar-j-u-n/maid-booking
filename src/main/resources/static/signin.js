'use strict';

/* Sign-in for the web pages (the customer app and the ops console), one component for both.
   A one-time code goes to the mobile number; the token that comes back is kept for this browser tab only
   (sessionStorage) and sent as "Authorization: Bearer …". Each role has its own session, so the ops console
   can be signed in as an admin and, to book, as a customer. In the dev profile the code is always 123456. */
const SignIn = (() => {
  const key = (role) => `maid-booking.session.${role}`;

  function session(role) {
    try { return JSON.parse(sessionStorage.getItem(key(role))); } catch { return null; }
  }

  async function post(path, body, token) {
    const headers = { Accept: 'application/json', 'Content-Type': 'application/json' };
    if (token) headers.Authorization = `Bearer ${token}`;
    let res;
    try {
      res = await fetch('/api/v1/auth' + path, { method: 'POST', headers, body: JSON.stringify(body ?? {}) });
    } catch {
      throw new Error('The booking server isn’t reachable. Check it is running, then try again.');
    }
    const data = await res.json().catch(() => null);
    if (!res.ok) {
      const fields = data?.errors ? Object.values(data.errors) : [];
      throw new Error(fields[0] || data?.detail || data?.title || `HTTP ${res.status}`);
    }
    return data;
  }

  /** Headers to add to an API call made as [role]: none when not signed in. */
  function header(role) {
    const s = session(role);
    return s?.token ? { Authorization: `Bearer ${s.token}` } : {};
  }

  /** Forgets the session here and ends it on the server. */
  function signOut(role) {
    const s = session(role);
    sessionStorage.removeItem(key(role));
    if (s?.token) post('/sign-out', {}, s.token).catch(() => {});
  }

  /** Forgets a session the server no longer accepts (a 401), without calling it. */
  function forget(role) { sessionStorage.removeItem(key(role)); }

  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) =>
    ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  /**
   * A form that signs in as [role]: number, then code. Calls onDone(session) once signed in.
   * [lede] says why sign-in is needed here. Uses the page's own .btn and .fine styles.
   */
  function form(role, { lede = '', onDone = () => {} } = {}) {
    const el = document.createElement('form');
    el.className = 'signin';
    el.noValidate = true;
    let challengeId = null;

    const show = (step, problem = '') => {
      el.innerHTML = step === 'mobile' ? `
        ${lede ? `<p class="fine">${esc(lede)}</p>` : ''}
        <label class="field">Mobile number
          <input name="mobile" inputmode="numeric" autocomplete="tel-national" maxlength="10" required
                 aria-describedby="signin-problem">
        </label>
        <p id="signin-problem" class="signin-problem" role="alert">${esc(problem)}</p>
        <button class="btn btn-primary btn-block" type="submit">Send code</button>` : `
        <label class="field">Code sent to your number
          <input name="code" inputmode="numeric" autocomplete="one-time-code" maxlength="6" required
                 aria-describedby="signin-problem">
        </label>
        <p id="signin-problem" class="signin-problem" role="alert">${esc(problem)}</p>
        <button class="btn btn-primary btn-block" type="submit">Sign in</button>
        <button class="btn btn-soft btn-quiet btn-block" type="button" data-signin="back">Use another number</button>`;
      el.querySelector('input').focus();
    };

    el.addEventListener('click', (event) => {
      if (event.target.closest('[data-signin="back"]')) { challengeId = null; show('mobile'); }
    });
    el.addEventListener('submit', async (event) => {
      event.preventDefault();
      const button = el.querySelector('[type="submit"]');
      button.disabled = true;
      try {
        if (!challengeId) {
          const mobile = el.elements.mobile.value.replace(/\D/g, '');
          challengeId = (await post('/code', { role, mobile })).challengeId;
          show('code');
        } else {
          const s = await post('/verify', { challengeId, code: el.elements.code.value.trim() });
          sessionStorage.setItem(key(role), JSON.stringify({ token: s.token, account: s.account }));
          onDone(s);
        }
      } catch (err) {
        show(challengeId ? 'code' : 'mobile', err.message);
      } finally {
        if (button.isConnected) button.disabled = false;
      }
    });
    show('mobile');
    return el;
  }

  return { session, header, signOut, forget, form };
})();
