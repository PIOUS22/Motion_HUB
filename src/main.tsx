import { createRoot } from 'react-dom/client';
import { useEffect, useReducer, useRef, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { reduce, type UpdateEvent } from './updateState';

type Entry = { name: string; repo: string; windowsName?: string };
const LABEL: Record<string, string> = { detected: 'Update available', downloading: 'Downloading', downloaded: 'Verifying',
  verified: 'Verified', installing: 'Installing', installed: 'Confirming version', confirmed: 'Installation successful', upToDate: 'Up to date' };

function Card({ entry }: { entry: Entry }) {
  const { name, repo } = entry;
  const app = entry.windowsName!;
  const [state, send] = useReducer(reduce, { kind: 'upToDate' });
  const [checked, setChecked] = useState(false);
  const [installed, setInstalled] = useState<string | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    const off = listen<UpdateEvent & { productId: string }>('update-event', ({ payload }) => {
      if (payload.productId === name) send(payload);
    });
    return () => { off.then((stop) => stop()); };
  }, []);

  async function run(job: () => Promise<void>) {
    setBusy(true); setError('');
    try { await job(); } catch (e) { setError(String(e)); send({ type: 'failed', reason: String(e) }); }
    setBusy(false);
  }
  const check = () => run(async () => {
    setChecked(false);
    const current = await invoke<string | null>('installed_version', { app });
    const latest = await invoke<string>('latest_version', { repo });
    setInstalled(current);
    if (state.kind === 'failed') send({ type: 'retry' });
    send({ type: 'checked', latest, installed: current ?? '' });
    setChecked(true);
  });
  const update = () => run(async () => {
    if (state.kind === 'upToDate') return;
    if (state.kind === 'failed') send({ type: 'retry' });
    await invoke('update', { productId: name, repo, suffix: '.exe', app, version: state.target });
  });

  const latestCheck = useRef(check);
  latestCheck.current = check;
  const busyRef = useRef(busy);
  busyRef.current = busy;
  useEffect(() => {
    const auto = () => { if (!busyRef.current) latestCheck.current(); };
    auto();
    const timer = setInterval(auto, 6 * 60 * 60 * 1000);
    return () => clearInterval(timer);
  }, []);

  return (
    <article>
      <h2>{name}</h2>
      <p role="status">
        {state.kind === 'failed' ? `Failed: ${state.reason}` : error ? error : !checked ? 'Not checked'
          : `${LABEL[state.kind]} · installed ${installed ?? 'none'}${state.kind !== 'upToDate' ? `, release ${state.target}` : ''}`}
      </p>
      {state.kind === 'downloading' && <progress max={100} value={state.percent} />}
      <div>
        <button onClick={check} disabled={busy}>Check for update</button>
        {checked && (state.kind === 'detected' || state.kind === 'failed') &&
          <button className="primary" onClick={update} disabled={busy}>{state.kind === 'failed' ? 'Retry' : 'Update now'}</button>}
      </div>
    </article>
  );
}

const css = `body{margin:0;background:#0B1020;color:#EEF2FF;font:14px Manrope,Segoe UI,sans-serif}
main{padding:24px;display:grid;gap:14px;grid-template-columns:repeat(auto-fill,minmax(280px,1fr))}
h1{margin:0;padding:24px 24px 0}h2{font-size:17px;margin:0}
article{background:#141B30;border:1px solid #26304D;border-radius:14px;padding:16px;display:grid;gap:10px}
label{display:grid;gap:4px;font-size:12px;color:#9AA7C7}
input{background:#0B1020;color:#EEF2FF;border:1px solid #26304D;border-radius:8px;padding:8px}
button{margin-right:8px;padding:8px 14px;border-radius:8px;border:1px solid #26304D;background:transparent;color:#EEF2FF}
button.primary{background:#2563EB}button:disabled{opacity:.5}progress{width:100%}`;

function App() {
  const [apps, setApps] = useState<Entry[]>([]);
  const [error, setError] = useState('');
  useEffect(() => { invoke<Entry[]>('catalog').then(setApps).catch((e) => setError(String(e))); }, []);
  return (<><style>{css}</style><h1>MOTION HUB</h1>
    <main>{error && <p role="alert">{error}</p>}
      {apps.filter((a) => a.windowsName).map((a) => <Card key={a.name} entry={a} />)}</main></>);
}

createRoot(document.getElementById('root')!).render(<App />);
