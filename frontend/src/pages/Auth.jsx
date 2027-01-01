import React, { useEffect, useRef, useState } from 'react';
import { Link, Navigate, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { Logo } from '../components/Icon';
import { useStore } from '../lib/store';
import { authStore, loadAuth } from '../lib/stores';
import { post } from '../lib/api';
import { useDocTitle } from '../lib/hooks';
import { inDesktopApp, onWindowsBrowser, startDesktopGoogle, finishDesktopGoogle } from '../lib/desktop';

function Shell({ title, children }) {
  return (
    <div className="auth-wrap">
      <main className="auth-card">
        <Logo />
        <h1>{title}</h1>
        {children}
      </main>
    </div>
  );
}

/** Links to the privacy and terms pages at the bottom of every sign-in page. */
function LegalLinks() {
  return (
    <>
      <WindowsLink />
      <nav className="auth-legal" aria-label="Legal"><Link to="/privacy">Privacy</Link><Link to="/terms">Terms</Link></nav>
    </>
  );
}

/** "Get Songs for Windows", on Windows computers, when this server has the Windows app. */
function WindowsLink() {
  const win = useStore(authStore, (s) => s.config && s.config.windows);
  if (!win || !onWindowsBrowser()) return null;
  return <p className="auth-windows"><a href={win.url} download data-testid="windows-download">Get Songs for Windows</a></p>;
}

function Field({ id, label, hint, ...rest }) {
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <input id={id} className="input" {...rest} />
      {hint && <span className="hint">{hint}</span>}
    </div>
  );
}

const GOOGLE_G = (
  <svg width="20" height="20" viewBox="0 0 48 48" aria-hidden="true">
    <path fill="#FFC107" d="M43.6 20.5H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 12.9 4 4 12.9 4 24s8.9 20 20 20 20-8.9 20-20c0-1.3-.1-2.4-.4-3.5z" />
    <path fill="#FF3D00" d="M6.3 14.7l6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z" />
    <path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z" />
    <path fill="#1976D2" d="M43.6 20.5H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.4-.4-3.5z" />
  </svg>
);

function GoogleButton({ label }) {
  const [waiting, setWaiting] = useState(false);
  if (inDesktopApp()) {
    // The Windows app: Google signs in in the computer's browser (lib/desktop.js), which hands back to the app.
    return (
      <>
        <button type="button" className="btn btn-block auth-google" data-testid="google-btn"
          onClick={() => { setWaiting(true); startDesktopGoogle(); }}>{GOOGLE_G}<span>{label}</span></button>
        {waiting && <p className="auth-note" role="status" data-testid="desktop-google-wait">Finish signing in in your browser. Songs opens again when you're done.</p>}
      </>
    );
  }
  return <a className="btn btn-block auth-google" href="/api/auth/google/start" data-testid="google-btn">{GOOGLE_G}<span>{label}</span></a>;
}

/** What a failed Google sign-in (/login?error=...) means, in plain words. */
const LOGIN_ERRORS = {
  approval_pending: 'Thanks for signing up. An admin needs to approve your account before your first sign-in. Once it is approved you can sign in any time.',
  invite_required: 'You need an invite to join. Ask an admin to invite your Google email address.',
  registration_closed: 'New accounts are closed right now. Ask an admin.',
  account_disabled: 'This account is turned off. Ask an admin.',
  google_denied: 'Google sign-in was cancelled.',
  google_in_use: 'That Google account is already linked to another Songs account.',
  setup_needed: 'No admin exists yet. Create one on the server first.',
};

// Extra reasons the browser can hand back to the Windows app (songs-desktop://auth?error=...).
const APP_ERRORS = {
  expired: 'That sign-in took too long. Try again.',
  signin_failed: 'Signing in with Google did not finish. Try again.',
  google_off: 'Google sign-in is turned off on this server. Use your email and password.',
};

function GoogleNotice() {
  const [sp] = useSearchParams();
  const app = sp.get('app_error');
  if (app) return <p className="form-error" role="status" data-testid="auth-notice">{LOGIN_ERRORS[app] || APP_ERRORS[app] || 'Google sign-in did not work. Try again.'}</p>;
  const code = sp.get('error');
  if (!code) return null;
  const pending = code === 'approval_pending';
  return <p className={pending ? 'auth-note' : 'form-error'} role="status" data-testid="auth-notice">{LOGIN_ERRORS[code] || 'Google sign-in did not work. Try again.'}</p>;
}

function useRedirect() {
  const loc = useLocation();
  const next = new URLSearchParams(loc.search).get('next');
  if (!next || !next.startsWith('/') || /[\\\x00-\x1f\x7f]/.test(next)) return '/';
  try {
    const target = new URL(next, window.location.origin);
    return target.origin === window.location.origin && !next.startsWith('//') ? target.pathname + target.search + target.hash : '/';
  } catch { return '/'; }
}

/** Until the server has said how people sign in here, neither the form nor a refusal is shown: the email form used to
 *  appear first and vanish under the person typing, and Sign up said "Registration is closed" for a moment. */
const Asking = ({ title }) => <Shell title={title}><p className="muted" role="status" data-testid="auth-loading">Loading…</p></Shell>;

export function Login() {
  useDocTitle('Log in');
  const cfg = useStore(authStore, (s) => s.config);
  const ready = useStore(authStore, (s) => s.configReady);
  const user = useStore(authStore, (s) => s.user);
  const nav = useNavigate();
  const next = useRedirect();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const [withEmail, setWithEmail] = useState(false);
  const [sp] = useSearchParams();
  const appCode = sp.get('app_code');
  const traded = useRef(false);
  useEffect(() => {
    // The Windows app, back from signing in with Google in the browser (lib/desktop.js)
    if (!appCode || traded.current) return;
    traded.current = true;
    setBusy(true);
    finishDesktopGoogle(appCode)
      .then(() => loadAuth())
      .then(() => nav('/', { replace: true }))
      .catch((er) => { setErr(er.message); setWithEmail(false); nav('/login', { replace: true }); })
      .finally(() => setBusy(false));
  }, [appCode, nav]);
  if (user) return <Navigate to={next} replace />;
  if (appCode && busy) return <Shell title="Welcome back"><p className="muted" role="status" data-testid="auth-loading">Signing in…</p></Shell>;
  const submit = async (e) => {
    e.preventDefault();
    setBusy(true); setErr('');
    try {
      await post('/api/auth/login', { email: email.trim(), password });
      await loadAuth();
      nav(next, { replace: true });
    } catch (er) { setErr(er.message); } finally { setBusy(false); }
  };
  if (!ready) return <Asking title="Welcome back" />;
  const canRegister = cfg.registration && cfg.registration !== 'closed' && cfg.registration !== 'off';
  const showForm = !cfg.google || withEmail;
  return (
    <Shell title="Welcome back">
      {cfg.setup_needed && <p className="form-error" role="status">No admin exists yet. Create one with <code>python app.py create-admin</code>.</p>}
      <GoogleNotice />
      {err && !showForm && <div className="form-error" role="alert" data-testid="auth-error">{err}</div>}
      {cfg.google && <GoogleButton label="Continue with Google" />}
      {cfg.google && !withEmail && (
        <button type="button" className="btn btn-ghost btn-block auth-alt" onClick={() => setWithEmail(true)} data-testid="use-email">Use email and password instead</button>
      )}
      {cfg.google && withEmail && <div className="divider">or</div>}
      {showForm && <form onSubmit={submit}>
        <Field id="email" label="Email" type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
        <Field id="password" label="Password" type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
        {err && <div className="form-error" role="alert" data-testid="auth-error">{err}</div>}
        <button className="btn btn-primary btn-block" type="submit" disabled={busy}>{busy ? 'Signing in…' : 'Log in'}</button>
      </form>}
      {showForm && <p className="muted" style={{ marginTop: 16 }}><Link to="/forgot-password">Forgot your password?</Link></p>}
      {canRegister && <div className="auth-switch"><span className="muted">Don't have an account?</span><Link to="/register">Sign up</Link></div>}
      <LegalLinks />
    </Shell>
  );
}

export function Register() {
  useDocTitle('Sign up');
  const cfg = useStore(authStore, (s) => s.config);
  const ready = useStore(authStore, (s) => s.configReady);
  const user = useStore(authStore, (s) => s.user);
  const nav = useNavigate();
  const [sp] = useSearchParams();
  const [f, setF] = useState({ email: '', password: '', display_name: '', invite: sp.get('invite') || '' });
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const [withEmail, setWithEmail] = useState(false);
  const [waiting, setWaiting] = useState('');
  if (user) return <Navigate to="/" replace />;
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  const submit = async (e) => {
    e.preventDefault();
    setBusy(true); setErr('');
    try {
      const r = await post('/api/auth/register', { ...f, email: f.email.trim() });
      if (r && r.pending) { setWaiting(r.message || LOGIN_ERRORS.approval_pending); return; }
      await loadAuth();
      nav('/', { replace: true });
    } catch (er) { setErr(er.message); } finally { setBusy(false); }
  };
  if (!ready) return <Asking title="Sign up to start listening" />;
  const closed = cfg.registration === 'closed' || cfg.registration === 'off' || cfg.registration === false;
  const showForm = !closed && !waiting && (!cfg.google || withEmail);
  return (
    <Shell title="Sign up to start listening">
      {closed && <p className="form-error" role="status">Registration is closed. Ask an admin for an invite.</p>}
      {waiting && <p className="auth-note" role="status" data-testid="auth-waiting">{waiting}</p>}
      {!closed && !waiting && cfg.registration === 'approval' && <p className="muted auth-hint">An admin approves new accounts before the first sign-in.</p>}
      {!closed && !waiting && <p className="muted auth-consent" data-testid="auth-consent">By signing up you agree to the <Link to="/terms">Terms</Link> and the <Link to="/privacy">Privacy</Link> page.</p>}
      {cfg.google && !closed && !waiting && <GoogleButton label="Sign up with Google" />}
      {cfg.google && !closed && !waiting && !withEmail && (
        <button type="button" className="btn btn-ghost btn-block auth-alt" onClick={() => setWithEmail(true)}>Sign up with email instead</button>
      )}
      {cfg.google && showForm && <div className="divider">or</div>}
      {showForm && <form onSubmit={submit}>
        <Field id="name" label="Display name" autoComplete="name" required value={f.display_name} onChange={set('display_name')} />
        <Field id="email" label="Email" type="email" autoComplete="username" required value={f.email} onChange={set('email')} />
        <Field id="password" label="Password" type="password" autoComplete="new-password" minLength={8} required value={f.password} onChange={set('password')} hint="At least 8 characters." />
        {cfg.registration !== 'open' && <Field id="invite" label={cfg.registration === 'invite' ? 'Invite code' : 'Invite code (optional)'} value={f.invite} onChange={set('invite')} required={cfg.registration === 'invite'} />}
        {err && <div className="form-error" role="alert" data-testid="auth-error">{err}</div>}
        <button className="btn btn-primary btn-block" type="submit" disabled={busy}>{busy ? 'Creating…' : 'Sign up'}</button>
      </form>}
      <div className="auth-switch"><span className="muted">Already have an account?</span><Link to="/login">Log in</Link></div>
      <LegalLinks />
    </Shell>
  );
}

export function Forgot() {
  useDocTitle('Reset password');
  const cfg = useStore(authStore, (s) => s.config);
  const [email, setEmail] = useState('');
  const [done, setDone] = useState(false);
  const [err, setErr] = useState('');
  const submit = async (e) => {
    e.preventDefault(); setErr('');
    try { await post('/api/auth/reset/request', { email: email.trim() }); setDone(true); } catch (er) { setErr(er.message); }
  };
  return (
    <Shell title="Reset your password">
      {cfg.mail === false ? (
        // No mail service on this server: saying "a link was sent" would be untrue. The admin can make a link instead.
        <p className="auth-note" role="status" data-testid="reset-no-mail">
          This server can't send email. Ask the admin for a reset link: they can make one for you in Admin, Users.
          {cfg.google && ' If you signed up with Google, just log in with Google.'}
        </p>
      ) : done ? <p role="status">If that email is registered, a reset link has been sent. Ask an admin if you do not receive one.</p> : (
        <form onSubmit={submit}>
          <Field id="email" label="Email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
          {err && <div className="form-error" role="alert">{err}</div>}
          <button className="btn btn-primary btn-block" type="submit">Send reset link</button>
        </form>
      )}
      <p className="muted" style={{ marginTop: 16 }}><Link to="/login">Back to log in</Link></p>
    </Shell>
  );
}

export function ResetPassword() {
  useDocTitle('Choose a new password');
  const [sp] = useSearchParams();
  const nav = useNavigate();
  const [password, setPassword] = useState('');
  const [err, setErr] = useState('');
  const submit = async (e) => {
    e.preventDefault(); setErr('');
    try { await post('/api/auth/reset/confirm', { token: sp.get('token') || '', password }); nav('/login', { replace: true }); } catch (er) { setErr(er.message); }
  };
  return (
    <Shell title="Choose a new password">
      <form onSubmit={submit}>
        <Field id="password" label="New password" type="password" autoComplete="new-password" minLength={8} required value={password} onChange={(e) => setPassword(e.target.value)} />
        {err && <div className="form-error" role="alert">{err}</div>}
        <button className="btn btn-primary btn-block" type="submit">Save password</button>
      </form>
    </Shell>
  );
}
