import { init, handle } from './core.js';
const ready = init();
onmessage = async e => { const { id, ...m } = e.data; try { const info = await ready; postMessage({ id, out: m.type === 'init' ? info : handle(m) }); } catch (x) { postMessage({ id, err: String(x) }); } };
