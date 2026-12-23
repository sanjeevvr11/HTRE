// Switches between the views and polls the engine.
import { get } from './common.js';
import * as stream from './stream.js';
import * as inspector from './inspector.js';
import * as rules from './rules.js';
import * as release from './release.js';

const VIEWS = { stream, inspector, rules, release };
const POLL_RUNNING = 300;
const POLL_IDLE = 2000;

let timer;

function openView(name) {
  for (const view of Object.keys(VIEWS)) {
    document.getElementById(view).hidden = view !== name;
    const tab = document.getElementById(`tab-${view}`);
    tab.setAttribute('aria-selected', String(view === name));
    tab.tabIndex = view === name ? 0 : -1;
  }
}

function openFromAddress() {
  const name = location.hash.slice(1).split('/')[0];
  openView(name in VIEWS ? name : 'stream');
}

/** Asks for the status now, and again later. Every view gets it. */
export async function refresh() {
  clearTimeout(timer);
  let wait = POLL_IDLE;
  try {
    const status = await get('/api/status');
    document.getElementById('connection').hidden = true;
    document.getElementById('demo-note').hidden = !status.demo;
    for (const view of Object.values(VIEWS)) {
      view.update(status);
    }
    wait = status.stream?.running ? POLL_RUNNING : POLL_IDLE;
  } catch (error) {
    if (!(error instanceof TypeError)) {
      throw error;
    }
    document.getElementById('connection').hidden = false;
  } finally {
    clearTimeout(timer);
    timer = setTimeout(refresh, wait);
  }
}

for (const [name, view] of Object.entries(VIEWS)) {
  view.build(document.getElementById(name), refresh);
  const tab = document.getElementById(`tab-${name}`);
  tab.addEventListener('click', () => { location.hash = name; });
  tab.addEventListener('keydown', (event) => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
    if (step) {
      const names = Object.keys(VIEWS);
      const next = names[(names.indexOf(name) + step + names.length) % names.length];
      location.hash = next;
      document.getElementById(`tab-${next}`).focus();
    }
  });
}
window.addEventListener('hashchange', openFromAddress);
openFromAddress();
refresh();
