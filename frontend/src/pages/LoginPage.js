import React, { useEffect, useRef, useState } from 'react';
import { apiCall, saveSession } from '../api';
import { CodeIcon } from '../icons';

const GOOGLE_SCRIPT = 'https://accounts.google.com/gsi/client';

export const passwordChecks = (password) => [
  { label: 'At least 8 characters', ok: password.length >= 8 },
  { label: 'A letter', ok: /\p{L}/u.test(password) },
  { label: 'A number', ok: /\d/.test(password) },
];

const post = (path, body) => apiCall(path, {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify(body),
});

const Field = ({ id, label, type = 'text', value, onChange, ...rest }) => {
  const [visible, setVisible] = useState(false);
  const isPassword = type === 'password';
  return (
    <div className="form-group">
      <input id={id} type={isPassword && visible ? 'text' : type} placeholder=" " value={value}
             onChange={(e) => onChange(e.target.value)} required {...rest} />
      <label htmlFor={id}>{label}</label>
      {isPassword && (
        <button type="button" className="reveal-btn" onClick={() => setVisible(!visible)}>
          {visible ? 'Hide' : 'Show'}
        </button>
      )}
    </div>
  );
};

// Google draws its own button; we only give it a place and receive the signed ID token.
const GoogleButton = ({ clientId, onCredential }) => {
  const holder = useRef(null);
  const callback = useRef(onCredential);
  callback.current = onCredential;

  useEffect(() => {
    const render = () => {
      if (!window.google || !holder.current) return;
      window.google.accounts.id.initialize({
        client_id: clientId,
        callback: (res) => callback.current(res.credential),
      });
      window.google.accounts.id.renderButton(holder.current, {
        theme: 'filled_black', size: 'large', width: 320, text: 'continue_with',
      });
    };
    if (window.google) { render(); return undefined; }
    let script = document.querySelector(`script[src="${GOOGLE_SCRIPT}"]`);
    if (!script) {
      script = document.createElement('script');
      script.src = GOOGLE_SCRIPT;
      script.async = true;
      document.head.appendChild(script);
    }
    script.addEventListener('load', render);
    return () => script.removeEventListener('load', render);
  }, [clientId]);

  return <div className="google-button" ref={holder} />;
};

const TITLES = {
  login: 'Sign in to continue your coding journey',
  register: 'Create your account',
  verify: 'Check your email',
  forgot: 'Reset your password',
  reset: 'Choose a new password',
};

const LoginPage = ({ onLogin }) => {
  const [mode, setMode] = useState('login');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [code, setCode] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [loading, setLoading] = useState(false);
  const [config, setConfig] = useState({ emailCodes: false, googleClientId: '' });

  useEffect(() => {
    let cancelled = false;
    apiCall('/auth/config')
      .then((data) => { if (!cancelled && data) setConfig(data); })
      .catch(() => { /* optional features stay hidden */ });
    return () => { cancelled = true; };
  }, []);

  const go = (next) => {
    setMode(next);
    setError('');
    setNotice('');
    setCode('');
    if (next === 'login' || next === 'register') {
      setPassword('');
      setConfirm('');
    }
  };

  const run = async (action) => {
    setError('');
    setLoading(true);
    try {
      await action();
    } catch (err) {
      setError(err.message || 'Something went wrong. Is the backend running?');
    } finally {
      setLoading(false);
    }
  };

  const finish = (response) => {
    if (!response || !response.token) throw new Error('Unexpected response from server');
    saveSession(response);
    onLogin({ userName: response.name, role: response.role || 'CANDIDATE' });
  };

  const checks = passwordChecks(password);
  const choosingPassword = mode === 'register' || mode === 'reset';

  const validateNewPassword = () => {
    if (checks.some((c) => !c.ok)) throw new Error('Password needs 8+ characters with a letter and a number.');
    if (password !== confirm) throw new Error('The two passwords do not match.');
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    run(async () => {
      if (mode === 'login') {
        finish(await post('/auth/login', { email, password }));
      } else if (mode === 'register') {
        validateNewPassword();
        if (config.emailCodes) {
          const res = await post('/auth/register/code', { email });
          go('verify');
          setNotice(res && res.message);
        } else {
          finish(await post('/auth/register', { name, email, password }));
        }
      } else if (mode === 'verify') {
        finish(await post('/auth/register', { name, email, password, code }));
      } else if (mode === 'forgot') {
        const res = await post('/auth/password/forgot', { email });
        go('reset');
        setPassword('');
        setConfirm('');
        setNotice(res && res.message);
      } else {
        validateNewPassword();
        finish(await post('/auth/password/reset', { email, code, password }));
      }
    });
  };

  const submitLabel = {
    login: 'Access Platform',
    register: config.emailCodes ? 'Send Verification Code' : 'Create Account',
    verify: 'Verify and Create Account',
    forgot: 'Email Me a Code',
    reset: 'Change Password',
  }[mode];

  return (
    <div className="login-page">
      <div className="login-card fade-in">
        <div className="login-header">
          <div style={{ display: 'flex', justifyContent: 'center', marginBottom: '1rem', color: 'var(--primary-glow)' }}>
            <CodeIcon />
          </div>
          <h1>CodeArena</h1>
          <p>{TITLES[mode]}</p>
        </div>

        {error && <div className="error-message" role="alert">{error}</div>}
        {notice && <div className="notice-message" role="status">{notice}</div>}

        {config.googleClientId && (mode === 'login' || mode === 'register') && (
          <>
            <GoogleButton clientId={config.googleClientId}
                          onCredential={(credential) => run(async () => finish(await post('/auth/google', { credential })))} />
            <div className="auth-divider"><span>or use email</span></div>
          </>
        )}

        <form onSubmit={handleSubmit}>
          {mode === 'register' && (
            <Field id="name" label="Full Name" value={name} onChange={setName} maxLength={50} autoComplete="name" />
          )}
          {(mode === 'login' || mode === 'register' || mode === 'forgot') && (
            <Field id="email" type="email" label="Email Address" value={email} onChange={setEmail} autoComplete="email" />
          )}
          {(mode === 'verify' || mode === 'reset') && (
            <Field id="code" label="6-digit code" value={code} onChange={(v) => setCode(v.replace(/\D/g, ''))}
                   inputMode="numeric" autoComplete="one-time-code" maxLength={6} pattern="\d{6}" />
          )}
          {(mode === 'login' || choosingPassword) && (
            <Field id="password" type="password" value={password} onChange={setPassword}
                   label={mode === 'register' ? 'Password (min. 8 characters)' : mode === 'reset' ? 'New password' : 'Password'}
                   autoComplete={mode === 'login' ? 'current-password' : 'new-password'} />
          )}
          {choosingPassword && (
            <>
              <ul className="password-checks">
                {checks.map((c) => <li key={c.label} className={c.ok ? 'ok' : ''}>{c.ok ? '✓' : '○'} {c.label}</li>)}
              </ul>
              <Field id="confirm" type="password" label="Confirm password" value={confirm} onChange={setConfirm}
                     autoComplete="new-password" />
            </>
          )}

          {mode === 'login' && config.emailCodes && (
            <div className="forgot-row">
              <button type="button" className="link-btn" onClick={() => go('forgot')}>Forgot password?</button>
            </div>
          )}

          <button type="submit" className="btn login-btn" disabled={loading}>
            {loading ? <span className="run-spinner"></span> : submitLabel}
          </button>
        </form>

        <div className="auth-switch">
          {mode === 'login' && <>Don't have an account? <button type="button" className="link-btn" onClick={() => go('register')}>Sign Up</button></>}
          {mode === 'register' && <>Already have an account? <button type="button" className="link-btn" onClick={() => go('login')}>Sign In</button></>}
          {mode === 'verify' && <button type="button" className="link-btn" onClick={() => { setMode('register'); setError(''); setNotice(''); setCode(''); }}>Change details or resend code</button>}
          {(mode === 'forgot' || mode === 'reset') && <button type="button" className="link-btn" onClick={() => go('login')}>Back to Sign In</button>}
        </div>
      </div>
    </div>
  );
};

export default LoginPage;
