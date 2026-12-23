// Stream view: start and stop a run, load the next quarter live, and watch the counters.
import { act, count, fill, h, number, post, show, table } from './common.js';

const SPEEDS = { 20000: '20,000 lines per second', 50000: '50,000 lines per second', 100000: '100,000 lines per second', 0: 'As fast as possible' };
const CHART = { height: 170, left: 56, right: 12, top: 12, bottom: 24 };

const file = h('select');
const speed = h('select', {}, ['20000', '50000', '100000', '0'].map((value) => h('option', { value, selected: value === '50000' }, SPEEDS[value])));
const start = h('button', { className: 'primary' }, 'Start');
const stop = h('button', {}, 'Stop');
const load = h('button', {}, 'Load next quarter');
const reset = h('button', {}, 'Reset tables');
const message = h('div', { className: 'gap' });
const inUse = h('p', { className: 'gap hint' });
const tiles = h('div', { className: 'tiles' });
const chart = h('div', { className: 'chart' });
const tables = h('div');
const edits = h('div');
const recent = h('div');
const log = h('ol', { className: 'log' });

let points = []; // {seconds, lines}
let events = []; // {seconds, name}
let quartersBefore = null;
let lastShown = '';

export function build(section, refresh) {
  show(section,
    h('div', { className: 'panel' },
      h('div', { className: 'row' },
        h('label', {}, 'Claim file', file), h('label', {}, 'Speed', speed), start, stop, load, reset),
      inUse, message),
    tiles,
    h('div', { className: 'columns wide-left' },
      h('div', {},
        h('div', { className: 'panel' }, h('h2', {}, 'Lines per second'), chart),
        h('div', { className: 'panel' }, h('h2', {}, 'Lines by quarter of service'), tables)),
      h('div', {},
        h('div', { className: 'panel' }, h('h2', {}, 'Edits by type'), edits),
        h('div', { className: 'panel' }, h('h2', {}, 'Recent edits'), recent),
        h('div', { className: 'panel' }, h('h2', {}, 'Log'), log))));

  const button = (element, path, body) => element.addEventListener('click', () => act(element, message, async () => {
    show(message);
    await post(path, body());
    await refresh();
  }));
  start.addEventListener('click', () => {
    points = [];
    events = [];
  });
  button(start, '/api/stream/start', () => ({ file: file.value, rate: Number(speed.value) }));
  button(stop, '/api/stream/stop', () => ({}));
  button(load, '/api/tables/load', () => ({ quarter: load.dataset.quarter }));
  button(reset, '/api/tables/reset', () => ({}));
}

export function update(status) {
  const run = status.stream;
  const running = run?.running ?? false;
  fill(file, status.files, status.files.at(-1));
  const next = status.quarters.find((quarter) => !status.quarters_in_use.includes(quarter));
  start.disabled = running || status.files.length === 0;
  stop.disabled = !running;
  load.disabled = !next;
  load.dataset.quarter = next ?? '';
  load.textContent = next ? `Load ${next} now` : 'All quarters loaded';
  reset.disabled = running || String(status.quarters_in_use) === String(status.quarters_at_start);
  inUse.textContent = `Tables in use: ${status.quarters_in_use.join(', ')}. Custom rules: ${status.custom_rules.join(', ') || 'none'}.`;
  show(log, status.log.map((entry) => h('li', {}, entry)));

  if (running && quartersBefore !== null) {
    for (const quarter of status.quarters_in_use.filter((q) => !quartersBefore.includes(q))) {
      events.push({ seconds: run.seconds, name: `${quarter} loaded` });
    }
  }
  quartersBefore = status.quarters_in_use;
  if (run?.error) {
    show(message, h('p', { className: 'problem', role: 'alert' }, run.error));
  }
  showRun(run, status);
}

function showRun(run, status) {
  const shown = JSON.stringify([run, status.quarters_in_use]);
  if (shown === lastShown) {
    return; // keeps text that somebody is selecting
  }
  lastShown = shown;
  if (!run) {
    showTiles(null);
    for (const place of [chart, tables, edits, recent]) {
      show(place, h('p', { className: 'hint' }, 'Start a stream to see this.'));
    }
    return;
  }
  if (points.length === 0 || run.seconds > points.at(-1).seconds) {
    points.push({ seconds: run.seconds, lines: run.lines_out });
  }
  showTiles(run);
  showChart();
  showTables(run, status);
  showEdits(run);
  showRecent(run);
}

function showTiles(run) {
  const tile = (name, value, more) => h('div', { className: 'tile' }, h('div', { className: 'name' }, name),
    h('div', { className: 'value' }, value), h('div', { className: 'more' }, more ?? ' '));
  if (!run) {
    show(tiles, tile('Lines in', '0'), tile('Lines out', '0'), tile('Average speed', '0'), tile('Lines with an edit', '0'));
    return;
  }
  const waiting = run.lines_in - run.lines_out;
  const balance = run.running ? `${count(waiting)} being checked`
    : waiting === 0 ? h('span', { className: 'badge good' }, 'In equals out') : h('span', { className: 'badge bad' }, `${count(waiting)} lost`);
  const share = run.lines_out ? `${(100 * run.with_edits / run.lines_out).toFixed(1)}% of lines` : ' ';
  show(tiles,
    tile('Lines in', count(run.lines_in), `${count(run.claims_in)} claims`),
    tile('Lines out', count(run.lines_out), balance),
    tile('Average speed', count(Math.round(run.lines_out / Math.max(run.seconds, 0.001))), `lines per second, ${run.seconds.toFixed(1)} s`),
    tile('Lines with an edit', count(run.with_edits), share));
}

/** Speed between two polls, as one line over time. */
function showChart() {
  const speeds = points.slice(1).map((point, i) => ({
    seconds: point.seconds, value: (point.lines - points[i].lines) / (point.seconds - points[i].seconds),
  }));
  if (speeds.length < 2) {
    show(chart, h('p', { className: 'hint' }, points.length && points.at(-1).lines > 0
      ? 'The run was too short to draw. Choose a slower speed to watch it.' : 'Waiting for the first results.'));
    return;
  }
  const { height, left, right, top, bottom } = CHART;
  const width = chart.clientWidth || 600; // 600 while the view is hidden
  const end = speeds.at(-1).seconds;
  const peak = niceCeiling(Math.max(...speeds.map((s) => s.value)));
  const x = (seconds) => left + (width - left - right) * (seconds / end);
  const y = (value) => height - bottom - (height - top - bottom) * (value / peak);

  const parts = [];
  for (const value of [0, peak / 2, peak]) {
    parts.push(svg('line', { class: 'grid', x1: left, x2: width - right, y1: y(value), y2: y(value) }),
      svg('text', { x: left - 6, y: y(value) + 4, 'text-anchor': 'end' }, value >= 1000 ? `${count(value / 1000)}k` : count(value)));
  }
  parts.push(svg('text', { x: left, y: height - 6 }, '0 s'),
    svg('text', { x: width - right, y: height - 6, 'text-anchor': 'end' }, `${end.toFixed(0)} s`));
  for (const event of events.filter((e) => e.seconds <= end)) {
    const onLeft = x(event.seconds) > width * 0.75;
    parts.push(svg('line', { class: 'event', x1: x(event.seconds), x2: x(event.seconds), y1: top, y2: height - bottom }),
      svg('text', { x: x(event.seconds) + (onLeft ? -5 : 5), y: height - bottom - 8, 'text-anchor': onLeft ? 'end' : 'start' }, event.name));
  }
  parts.push(svg('polyline', { class: 'series', points: speeds.map((s) => `${x(s.seconds)},${y(s.value)}`).join(' ') }));
  const cross = svg('line', { class: 'cross', y1: top, y2: height - bottom, visibility: 'hidden' });
  const drawing = svg('svg', { viewBox: `0 0 ${width} ${height}`, role: 'img',
    'aria-label': `Lines per second over ${end.toFixed(0)} seconds` }, ...parts, cross);
  const tooltip = h('div', { className: 'tooltip', hidden: true });
  drawing.addEventListener('pointermove', (event) => {
    const box = drawing.getBoundingClientRect();
    const at = ((event.clientX - box.left) / box.width * width - left) / (width - left - right) * end;
    const nearest = speeds.reduce((a, b) => (Math.abs(b.seconds - at) < Math.abs(a.seconds - at) ? b : a));
    cross.setAttribute('x1', x(nearest.seconds));
    cross.setAttribute('x2', x(nearest.seconds));
    cross.setAttribute('visibility', 'visible');
    tooltip.hidden = false;
    tooltip.textContent = `${nearest.seconds.toFixed(1)} s: ${count(Math.round(nearest.value))} lines per second`;
    const position = x(nearest.seconds) / width * box.width;
    tooltip.style.left = `${Math.min(position + 8, box.width - tooltip.offsetWidth)}px`;
  });
  drawing.addEventListener('pointerleave', () => {
    cross.setAttribute('visibility', 'hidden');
    tooltip.hidden = true;
  });
  show(chart, drawing, tooltip);
}

function niceCeiling(value) {
  const power = 10 ** Math.floor(Math.log10(Math.max(value, 1)));
  return [1, 2, 4, 5, 10].map((step) => step * power).find((step) => step >= value);
}

function svg(tag, attributes, ...children) {
  const element = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [name, value] of Object.entries(attributes)) {
    element.setAttribute(name, value);
  }
  element.append(...children);
  return element;
}

function showTables(run, status) {
  const quarters = new Map();
  for (const row of run.by_tables) {
    const sum = quarters.get(row.quarter) ?? { checked: 0, missing: 0 };
    sum.checked += row.checked;
    sum.missing += row.without_table;
    quarters.set(row.quarter, sum);
  }
  const most = Math.max(...[...quarters.values()].map((q) => q.checked + q.missing), 1);
  const part = (lines, style) => {
    const piece = h('i', { className: style, title: `${count(lines)} lines` });
    piece.style.width = `${100 * lines / most}%`;
    return lines ? piece : null;
  };
  show(tables,
    table(['Quarter', 'Tables', number('Checked'), number('No table version'), ''], [...quarters].map(([quarter, lines]) => [
      quarter,
      status.quarters_in_use.includes(quarter) ? h('span', { className: 'badge good' }, 'loaded') : h('span', { className: 'badge warn' }, 'not loaded'),
      number(lines.checked), number(lines.missing),
      h('div', { className: 'bar' }, part(lines.checked, ''), part(lines.missing, 'rest'))])),
    h('div', { className: 'legend' }, h('span', {}, h('i'), 'Checked'), h('span', {}, h('i', { className: 'rest' }), 'No table version')));
}

function showEdits(run) {
  const types = [['PTP, code pairs', run.ptp], ['MUE, unit limits', run.mue], ['Custom rules', run.custom]];
  const most = Math.max(...types.map(([, n]) => n), 1);
  show(edits,
    table(['Type', number('Edits'), ''], types.map(([name, n]) => {
      const piece = h('i');
      piece.style.width = `${100 * n / most}%`;
      return [name, number(n), h('div', { className: 'bar' }, n ? piece : null)];
    })),
    h('p', { className: 'gap hint' }, `${count(run.bypassed)} PTP edits were bypassed by a modifier.`));
}

function showRecent(run) {
  show(recent, h('ul', { className: 'plain' }, run.recent.slice(0, 6).map((line) => h('li', {},
    h('button', { className: 'link', onclick: () => {
      location.hash = `inspector/${encodeURIComponent(run.file)}/${encodeURIComponent(line.claim_id)}`;
    } }, `Claim ${line.claim_id}`), ` line ${line.line_no}: `, h('code', {}, line.edits[0].rule_id),
    line.edits.length > 1 ? ` and ${line.edits.length - 1} more` : ''))));
}
