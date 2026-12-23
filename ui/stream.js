// Live stream: start and stop a run, load the next quarter live, and watch the counters.
import { codePill, count, empty, field, fill, h, icon, pill, plural, post, problems, right, show, svg, table, tabs, track } from './common.js';

const SPEEDS = { 20000: '20,000 lines per second', 50000: '50,000 lines per second', 100000: '100,000 lines per second', 0: 'As fast as possible' };
const CHART = { height: 252, left: 64, right: 16, top: 16, bottom: 36 };
const TABS = { '#stream': 'Throughput and quarters', '#stream/edits': 'Edits and log' };

const file = h('select', { className: 'mono' });
const speed = h('select', {}, ['20000', '50000', '100000', '0'].map((value) => h('option', { value, selected: value === '50000' }, SPEEDS[value])));
const start = h('button', { className: 'primary' }, icon('play'), 'Start');
const stop = h('button', { className: 'outline' }, icon('x'), 'Stop');
const load = h('button', { className: 'quarter' });
const reset = h('button', {}, icon('reset'), 'Reset tables');
const message = h('div', { className: 'message' });
const cards = h('section', { className: 'grid4', 'aria-label': 'Counters' });
const tabBar = h('div');
const chart = h('div', { className: 'chart' });
const quarters = h('div');
const edits = h('div');
const recent = h('div');
const log = h('ul', { className: 'log', tabIndex: 0, 'aria-label': 'Log, newest first' });
const main = h('section', { className: 'panel fill stream-main' },
  h('div', {}, h('h2', {}, 'Lines per second'), chart), h('div', {}, h('h2', {}, 'Lines by quarter of service'), quarters));
const details = h('section', { className: 'panel fill stream-edits' },
  h('div', {}, h('h2', {}, 'Edits by type'), edits), h('div', {}, h('h2', {}, 'Recent edits'), recent), h('div', {}, h('h2', {}, 'Log, newest first'), log));

let points = []; // {seconds, lines}
let events = []; // {seconds, name}
let quartersBefore = null;
let lastStatus = null;
let lastShown = '';
let stopped = false;
let busy = false; // a button is waiting for the engine

export function build(section, refresh) {
  show(section,
    h('section', { className: 'panel controls', 'aria-label': 'Controls' },
      h('div', { className: 'bar-row' }, field('Claim file', file, 'w214'), field('Speed', speed, 'w256'), start, stop, h('span', { className: 'push' }), load, reset)),
    message, cards, tabBar, main, details);

  const command = (button, path, body) => button.addEventListener('click', async () => {
    busy = true;
    setButtons();
    show(message);
    try {
      await post(path, body());
    } catch (error) {
      show(message, problems(error));
    }
    busy = false;
    await refresh();
  });
  command(start, '/api/stream/start', () => {
    points = [];
    events = [];
    stopped = false;
    return { file: file.value, rate: Number(speed.value) };
  });
  command(stop, '/api/stream/stop', () => {
    stopped = true;
    return {};
  });
  command(load, '/api/tables/load', () => ({ quarter: load.dataset.quarter }));
  command(reset, '/api/tables/reset', () => ({}));
}

export function open([part]) {
  const current = part === 'edits' ? '#stream/edits' : '#stream';
  show(tabBar, tabs('Stream results', TABS, current));
  main.hidden = part === 'edits';
  details.hidden = part !== 'edits';
  lastShown = ''; // the chart needs its real width
  if (lastStatus) {
    showRun();
  }
}

/** One word for the top bar. */
export function state(run) {
  return !run ? 'Ready' : run.running ? 'Running' : run.error ? 'Failed' : stopped ? 'Stopped' : 'Finished';
}

export function update(status) {
  const run = status.stream;
  if (run?.running && quartersBefore !== null) {
    for (const quarter of status.quarters_in_use.filter((q) => !quartersBefore.includes(q))) {
      events.push({ seconds: run.seconds, name: `${quarter} loaded` });
    }
  }
  quartersBefore = status.quarters_in_use;
  if (run && (points.length === 0 || run.seconds > points.at(-1).seconds)) {
    points.push({ seconds: run.seconds, lines: run.lines_out });
  }
  lastStatus = status;
  fill(file, status.files, status.files.at(-1));
  setButtons();
  if (run?.error) {
    show(message, h('p', { className: 'problem', role: 'alert' }, icon('alert'), run.error));
  }
  showRun();
}

function setButtons() {
  const running = lastStatus?.stream?.running ?? false;
  const next = lastStatus?.quarters.find((quarter) => !lastStatus.quarters_in_use.includes(quarter));
  start.disabled = busy || running || !lastStatus?.files.length;
  stop.disabled = busy || !running;
  load.disabled = busy || !next;
  reset.disabled = busy || running || !lastStatus;
  load.dataset.quarter = next ?? '';
  load.classList.toggle('done', lastStatus !== null && !next);
  show(load, icon(next ? 'layers' : 'check'), next ? `Load ${next} now` : 'All quarters loaded');
}

function showRun() {
  const run = lastStatus.stream;
  const shown = JSON.stringify([run, lastStatus.quarters_in_use, lastStatus.log]);
  if (shown === lastShown) {
    return; // keeps text that somebody is selecting
  }
  lastShown = shown;
  showCards(run);
  show(log, lastStatus.log.map((entry) => h('li', {}, entry)));
  if (!run) {
    for (const place of [chart, quarters, edits, recent]) {
      show(place, empty('Start a stream to see this.', 'play'));
    }
    return;
  }
  showChart();
  showQuarters(run);
  showEdits(run);
  if (!recent.matches(':hover, :focus-within')) { // the links must not move away from the pointer
    showRecent(run);
  }
}

function showCards(run) {
  const card = (name, value, more, style = '') => h('div', { className: `number-card ${style}` }, name, h('strong', {}, value), h('div', {}, more));
  if (!run) {
    show(cards, card('Lines in', '0', '0 claims'), card('Lines out', '0', '0 being checked'), card('Average speed', '0', 'lines per second'),
      card('Lines with an edit', '0', '0% of lines'));
    return;
  }
  const waiting = run.lines_in - run.lines_out;
  const equal = !run.running && waiting === 0;
  const balance = run.running ? `${count(waiting)} being checked`
    : equal ? h('span', { className: 'equal' }, icon('ok'), 'In equals out') : h('span', { className: 'equal lost' }, icon('alert'), `${count(waiting)} lost`);
  show(cards,
    card('Lines in', count(run.lines_in), plural(run.claims_in, 'claim')),
    card('Lines out', count(run.lines_out), balance, equal ? 'done' : ''),
    card('Average speed', count(Math.round(run.lines_out / Math.max(run.seconds, 0.001))), `lines per second, ${run.seconds.toFixed(1)} s`),
    card('Lines with an edit', count(run.with_edits), run.lines_out ? `${(100 * run.with_edits / run.lines_out).toFixed(1)}% of lines` : '0% of lines'));
}

/** Speed between two polls, as one line over time. */
function showChart() {
  const speeds = points.slice(1).map((point, i) => ({
    seconds: point.seconds, value: (point.lines - points[i].lines) / (point.seconds - points[i].seconds),
  }));
  if (speeds.length < 2) {
    show(chart, empty(lastStatus.stream.running ? 'Waiting for the first results.'
      : 'There is too little of this run to draw. Choose a slower speed to watch it.', 'pulse'));
    return;
  }
  const { height, left, right: rightSpace, top, bottom } = CHART;
  const width = chart.clientWidth || 560; // 560 while the view is hidden
  const end = speeds.at(-1).seconds;
  const peak = niceCeiling(Math.max(...speeds.map((s) => s.value)));
  const x = (seconds) => left + (width - left - rightSpace) * (seconds / end);
  const y = (value) => height - bottom - (height - top - bottom) * (value / peak);

  const parts = [];
  for (const value of [0, peak / 2, peak]) {
    parts.push(svg('line', { class: value ? 'line' : 'base', x1: left, x2: width - rightSpace, y1: y(value), y2: y(value) }),
      svg('text', { x: left - 12, y: y(value) + 6, 'text-anchor': 'end' }, shortNumber(value)));
  }
  const step = niceCeiling(end / 8);
  for (let second = 0; second <= end; second += step) {
    parts.push(svg('text', { x: x(second), y: height - 8, 'text-anchor': 'middle' }, `${+second.toFixed(1)} s`));
  }
  events.filter((e) => e.seconds <= end).forEach((event, i) => {
    const at = x(event.seconds);
    const box = Math.min(at, width - 140);
    const level = top + 6 + 34 * (i % 4);
    parts.push(svg('line', { class: 'event', x1: at, x2: at, y1: level + 30, y2: height - bottom }),
      svg('rect', { x: box, y: level, width: 140, height: 30, rx: 6 }),
      svg('text', { class: 'event-name', x: box + 70, y: level + 21, 'text-anchor': 'middle' }, event.name));
  });
  const last = speeds.at(-1);
  parts.push(svg('polyline', { class: 'series', points: speeds.map((s) => `${x(s.seconds)},${y(s.value)}`).join(' ') }),
    svg('circle', { cx: x(last.seconds), cy: y(last.value), r: 6 }));
  const cross = svg('line', { class: 'cross', y1: top, y2: height - bottom, visibility: 'hidden' });
  const drawing = svg('svg', { viewBox: `0 0 ${width} ${height}`, role: 'img',
    'aria-label': `Lines per second over ${end.toFixed(0)} seconds. ${events.map((e) => `${e.name} at ${e.seconds.toFixed(1)} seconds.`).join(' ')}` }, ...parts, cross);
  const tooltip = h('div', { className: 'tooltip', hidden: true });
  drawing.addEventListener('pointermove', (event) => {
    const box = drawing.getBoundingClientRect();
    const at = ((event.clientX - box.left) / box.width * width - left) / (width - left - rightSpace) * end;
    const nearest = speeds.reduce((a, b) => (Math.abs(b.seconds - at) < Math.abs(a.seconds - at) ? b : a));
    cross.setAttribute('x1', x(nearest.seconds));
    cross.setAttribute('x2', x(nearest.seconds));
    cross.setAttribute('visibility', 'visible');
    tooltip.hidden = false;
    tooltip.textContent = `${nearest.seconds.toFixed(1)} s: ${count(Math.round(nearest.value))} lines per second`;
    tooltip.style.left = `${Math.min(x(nearest.seconds) + 8, width - tooltip.offsetWidth)}px`;
  });
  drawing.addEventListener('pointerleave', () => {
    cross.setAttribute('visibility', 'hidden');
    tooltip.hidden = true;
  });
  show(chart, drawing, tooltip);
}

function niceCeiling(value) {
  const power = 10 ** Math.floor(Math.log10(Math.max(value, 0.1)));
  return [1, 2, 4, 5, 10].map((step) => step * power).find((step) => step >= value);
}

function shortNumber(value) {
  return value >= 1e6 ? `${count(value / 1e6)}M` : value >= 1000 ? `${count(value / 1000)}k` : count(value);
}

function showQuarters(run) {
  const sums = new Map();
  for (const row of run.by_tables) {
    const sum = sums.get(row.quarter) ?? { checked: 0, missing: 0 };
    sum.checked += row.checked;
    sum.missing += row.without_table;
    sums.set(row.quarter, sum);
  }
  const loaded = (quarter) => lastStatus.quarters_in_use.includes(quarter);
  const missing = [...sums].filter(([, lines]) => lines.missing > 0).map(([quarter]) => quarter);
  const waiting = missing.filter((quarter) => !loaded(quarter));
  show(quarters,
    table(['Quarter', 'Tables', right('Checked'), right('No table version')], [...sums].map(([quarter, lines]) => [
      h('span', { className: 'mono' }, quarter),
      loaded(quarter) ? pill('good', 'loaded', 'check') : pill('warn', 'not loaded', 'minus'),
      right(h('strong', {}, count(lines.checked))),
      right(lines.missing ? pill('square', count(lines.missing)) : '0')]), sums.size > 3 ? 'many' : ''),
    waiting.length ? h('p', { className: 'hint gap-small' }, `${waiting.join(' and ')} is not loaded, so its lines are not checked. The engine says so for each line.`)
      : missing.length ? h('p', { className: 'hint gap-small' }, `${missing.join(' and ')} lines that came before the load have no table version. Every line after the load is checked.`)
        : null);
}

function showEdits(run) {
  const types = [['PTP, code pairs', run.ptp, 'ptp'], ['MUE, unit limits', run.mue, ''], ['Custom rules', run.custom, 'quiet']];
  const most = Math.max(...types.map(([, n]) => n), 1);
  show(edits, types.map(([name, n, style]) => h('div', { className: 'type' }, h('span', {}, name), h('strong', {}, count(n)), track(n, most, style))),
    h('p', { className: 'bypassed' }, pill('bypass', count(run.bypassed), 'pulse'), 'PTP edits were bypassed by a modifier.'));
}

function showRecent(run) {
  if (run.recent.length === 0) {
    show(recent, h('p', { className: 'hint' }, 'No edits yet.'));
    return;
  }
  show(recent, h('ul', { className: 'recent' }, run.recent.slice(0, 4).map((line) => h('li', {},
    h('span', {}, h('a', { href: `#inspector/${encodeURIComponent(run.file)}/${encodeURIComponent(line.claim_id)}` }, line.claim_id),
      h('span', { className: 'hint' }, ` line ${line.line_no}`)),
    h('span', { className: 'chips' }, line.edits.length > 1 ? h('span', { className: 'small' }, `+${line.edits.length - 1}`) : null,
      codePill('bad', line.edits[0].rule_id))))),
  h('p', { className: 'small gap-small' }, 'Each claim opens in the Claim inspector.'));
}
