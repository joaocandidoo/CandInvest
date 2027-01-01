/* ==========================================================================
   CandInvest — API HTTP & Autenticacao
   ========================================================================== */

/* ==========================================================================
   2. Cliente HTTP Autenticado & Gestao de Sessao (Login / Cadastro / Logout)
   ========================================================================== */

async function apiFetch(url, options = {}) {
  const res = await fetch(url, { credentials: 'same-origin', ...options });
  if (res.status === 401 && !url.startsWith('/api/auth/')) {
    enterUnauthenticatedState();
    throw new Error('NAO_AUTENTICADO');
  }
  return res;
}

async function initAuthSession() {
  try {
    const res = await fetch('/api/auth/me', { credentials: 'same-origin' });
    const data = await res.json();
    if (data.authenticated && data.user) {
      enterAuthenticatedState(data.user);
    } else {
      enterUnauthenticatedState();
    }
  } catch (_) {
    enterUnauthenticatedState();
  }
}

function enterUnauthenticatedState() {
  state.user = null;
  state.portfolioData = null;
  if (state.opportunitiesTimer) {
    clearInterval(state.opportunitiesTimer);
    state.opportunitiesTimer = null;
  }
  document.getElementById('app-shell').classList.add('hidden');
  document.getElementById('auth-shell').classList.remove('hidden');
}

function enterAuthenticatedState(user) {
  state.user = user;
  state.lastInteractionId = null;
  state.chatSessionId = newSessionId();

  document.getElementById('auth-shell').classList.add('hidden');
  document.getElementById('app-shell').classList.remove('hidden');

  const initials = (user.name || user.login || 'CI')
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map(p => p[0]?.toUpperCase() || '')
    .join('') || 'CI';

  document.getElementById('user-avatar-initials').textContent = initials;
  document.getElementById('user-display-name').textContent = user.name || user.login;

  resetZeIaWelcome(user.name);
  syncCurrencySwitchers();
  applyBeginnerMode(state.beginnerMode);
  showHomeView();
  switchMainTab('overview');

  loadPortfolio();
  loadOpportunitiesNow();
  loadGlobalOpportunities();
  loadAiStatus();
  loadMarketNews(false);

  if (state.opportunitiesTimer) clearInterval(state.opportunitiesTimer);
  state.opportunitiesTimer = setInterval(() => {
    loadOpportunitiesNow();
    if (state.activeTab === 'global') loadGlobalOpportunities();
  }, 60000);
}

function switchAuthMode(mode) {
  const isLogin = mode === 'login';
  document.getElementById('tab-btn-login').classList.toggle('active', isLogin);
  document.getElementById('tab-btn-register').classList.toggle('active', !isLogin);
  document.getElementById('login-form').classList.toggle('hidden', !isLogin);
  document.getElementById('register-form').classList.toggle('hidden', isLogin);
  hideAuthFeedback();
}

function showAuthFeedback(msg) {
  const el = document.getElementById('auth-feedback');
  el.textContent = msg;
  el.classList.remove('hidden');
}

function hideAuthFeedback() {
  const el = document.getElementById('auth-feedback');
  el.textContent = '';
  el.classList.add('hidden');
}

async function handleLoginSubmit(ev) {
  ev.preventDefault();
  hideAuthFeedback();
  const login = document.getElementById('login-identifier').value.trim();
  const password = document.getElementById('login-password').value;

  const res = await fetch('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'same-origin',
    body: JSON.stringify({ login, password })
  });
  const body = await res.json();
  if (!res.ok) {
    showAuthFeedback(body.message || 'Falha ao autenticar.');
    return;
  }
  document.getElementById('login-password').value = '';
  enterAuthenticatedState(body.user);
}

async function handleRegisterSubmit(ev) {
  ev.preventDefault();
  hideAuthFeedback();
  const name = document.getElementById('reg-name').value.trim();
  const login = document.getElementById('reg-login').value.trim();
  const password = document.getElementById('reg-password').value;
  const confirm = document.getElementById('reg-confirm').value;

  if (password !== confirm) {
    showAuthFeedback('As senhas digitadas nao conferem.');
    return;
  }

  const res = await fetch('/api/auth/register', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'same-origin',
    body: JSON.stringify({ name, login, password })
  });
  const body = await res.json();
  if (!res.ok) {
    showAuthFeedback(body.message || 'Nao foi possivel criar sua conta.');
    return;
  }
  document.getElementById('register-form').reset();
  enterAuthenticatedState(body.user);
  showToast(`Bem-vindo, ${body.user.name}! Sua carteira privada foi criada.`);
}

async function handleLogout() {
  await fetch('/api/auth/logout', { method: 'POST', credentials: 'same-origin' });
  enterUnauthenticatedState();
}
