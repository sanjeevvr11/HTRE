// Home, sign in, and the frame around the four views. Polls the engine.
import { codePill, get, icon, pill, show } from './common.js';
import * as stream from './stream.js';
import * as inspector from './inspector.js';
import * as rules from './rules.js';
import * as release from './release.js';

const VIEWS = {
  stream: { view: stream, title: 'Live stream', hint: 'Claims flow through while a new quarter loads.' },
  inspector: { view: inspector, title: 'Claim inspector', hint: 'Every decision is explained.' },
  rules: { view: rules, title: 'Rule editor', hint: 'Write a rule in plain words, check it, test it, publish it.' },
  release: { view: release, title: 'Release analyzer', hint: 'What a new quarter changes, and for which claims.' },
};
const PAGES = ['home', 'signin', 'app'];
const POLL_RUNNING = 300;
const POLL_IDLE = 2000;
const NAME = 'htre-visitor';

const element = (id) => document.getElementById(id);

/** The screens are drawn for this size. Other windows show them larger or smaller, so that each fits without scrolling. */
const DESIGN = { width: 1440, height: 810, smallest: 0.8, largest: 2 };

function fitWindow() {
  const wanted = Math.min(window.innerWidth / DESIGN.width, window.innerHeight / DESIGN.height);
  const zoom = Math.min(Math.max(wanted, DESIGN.smallest), DESIGN.largest);
  document.documentElement.style.zoom = zoom;
  document.documentElement.style.setProperty('--height', `${window.innerHeight / zoom}px`);
}

let timer;
let afterSignIn = '#stream';

/** The address is #home, #signin, or a view with its parts, such as #stream/edits. */
function openFromAddress() {
  const [name, ...parts] = location.hash.slice(1).split('/').map(decodeURIComponent);
  const visitor = localStorage.getItem(NAME);
  if (name in VIEWS && !visitor) {
    // Not a protection, only a welcome: the engine has no accounts and answers only this computer.
    afterSignIn = location.hash;
    location.replace('#signin');
    return;
  }
  const page = name in VIEWS ? 'app' : name === 'signin' ? 'signin' : 'home';
  for (const id of PAGES) {
    element(id).hidden = id !== page;
  }
  if (page === 'signin') {
    element('visitor').value = visitor ?? '';
    element('visitor').focus();
  }
  if (page === 'app') {
    openView(name, parts, visitor);
  }
}

function openView(name, parts, visitor) {
  for (const id of Object.keys(VIEWS)) {
    element(id).hidden = id !== name;
  }
  for (const link of document.querySelectorAll('[data-view]')) {
    link.toggleAttribute('aria-current', link.dataset.view === name);
    if (link.dataset.view === name) {
      link.setAttribute('aria-current', 'page');
    }
  }
  element('view-title').textContent = VIEWS[name].title;
  element('view-hint').textContent = VIEWS[name].hint;
  element('run-state').hidden = name !== 'stream';
  element('visitor-name').textContent = visitor;
  element('initial').textContent = [...visitor][0].toUpperCase();
  VIEWS[name].view.open(parts);
}

element('entry-form').addEventListener('submit', (event) => {
  event.preventDefault();
  const name = element('visitor').value.trim();
  if (name) {
    localStorage.setItem(NAME, name);
    location.hash = afterSignIn;
    afterSignIn = '#stream';
  }
});
element('leave').addEventListener('click', () => localStorage.removeItem(NAME));

/** The loaded quarters. Many of them become one range, because the top bar has no room for each. */
function loadedChips(status) {
  const { quarters, quarters_in_use: inUse } = status;
  if (inUse.length <= 2) {
    return inUse;
  }
  const start = quarters.indexOf(inUse[0]);
  const together = String(quarters.slice(start, start + inUse.length)) === String(inUse);
  return [together ? `${inUse[0]} to ${inUse.at(-1)}` : `${inUse.length} quarters`];
}

let shownTop = '';

function showTop(status) {
  const state = stream.state(status.stream);
  const chips = loadedChips(status);
  if (shownTop === state + chips) {
    return;
  }
  shownTop = state + chips;
  show(element('loaded'), chips.map((text) => {
    const chip = codePill('good', text);
    chip.prepend(icon('check'));
    return chip;
  }));
  const shown = { Ready: ['', 'Ready'], Running: ['good', 'Running'], Finished: ['good', 'Finished', 'check'], Stopped: ['', 'Stopped'], Failed: ['bad', 'Failed', 'alert'] };
  const label = pill(...shown[state]);
  if (state === 'Running') {
    label.prepend(Object.assign(document.createElement('span'), { className: 'dot' }));
  }
  show(element('run-state'), label);
}

/** Asks for the status now, and again later. Every view gets it. */
export async function refresh() {
  clearTimeout(timer);
  let wait = POLL_IDLE;
  try {
    const status = await get('/api/status');
    element('connection').hidden = true;
    element('demo-note').hidden = !status.demo;
    for (const { view } of Object.values(VIEWS)) {
      view.update(status);
    }
    showTop(status);
    wait = status.stream?.running ? POLL_RUNNING : POLL_IDLE;
  } catch (error) {
    if (!(error instanceof TypeError)) {
      throw error;
    }
    element('connection').hidden = false;
  } finally {
    clearTimeout(timer);
    timer = setTimeout(refresh, wait);
  }
}

for (const [name, { view }] of Object.entries(VIEWS)) {
  view.build(element(name), refresh);
}
window.addEventListener('hashchange', openFromAddress);
window.addEventListener('resize', fitWindow);
fitWindow();
openFromAddress();
refresh();
