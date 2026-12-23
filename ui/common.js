// Small helpers shared by the four views.

/** Makes an element. Text always goes in as text, never as HTML. */
export function h(tag, properties = {}, ...children) {
  const element = document.createElement(tag);
  for (const [name, value] of Object.entries(properties)) {
    if (name.startsWith('on')) {
      element.addEventListener(name.slice(2), value);
    } else if (name in element && name !== 'list') {
      element[name] = value;
    } else {
      element.setAttribute(name, value);
    }
  }
  element.append(...children.flat().filter((child) => child !== null && child !== undefined));
  return element;
}

export function show(container, ...children) {
  container.replaceChildren(...children.flat().filter((child) => child !== null && child !== undefined));
}

export class ApiError extends Error {
  constructor(problems) {
    super(problems.join('; '));
    this.problems = problems;
  }
}

async function request(path, options) {
  const response = await fetch(path, options);
  const body = await response.json();
  if (!response.ok) {
    throw new ApiError(body.problems ?? [body.error ?? response.statusText]);
  }
  return body;
}

export function get(path, parameters = {}) {
  return request(`${path}?${new URLSearchParams(parameters)}`);
}

export function post(path, body = {}) {
  return request(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
}

/** Runs an action of a button: disables the button meanwhile, and shows a failure in `output`. */
export async function act(button, output, action) {
  button.disabled = true;
  try {
    await action();
  } catch (error) {
    show(output, problems(error));
  } finally {
    button.disabled = false;
  }
}

export function problems(error) {
  const texts = error instanceof ApiError ? error.problems : ['The engine does not answer.'];
  return h('ul', { className: 'plain problem', role: 'alert' }, texts.map((text) => h('li', {}, text)));
}

export const count = (n) => Number(n).toLocaleString('en-US');
export const money = (n) => Number(n).toLocaleString('en-US', { style: 'currency', currency: 'USD' });

/** Fills a select, and keeps the choice if it is still there. */
export function fill(select, values, preferred, label = (value) => value) {
  const wanted = values.includes(select.value) ? select.value : preferred;
  show(select, values.map((value) => h('option', { value, selected: value === wanted }, label(value))));
}

export function table(headings, rows) {
  const cell = (tag, content) => {
    const numeric = content !== null && typeof content === 'object' && 'number' in content;
    return h(tag, { className: numeric ? 'number' : '' }, numeric ? content.number : content ?? '');
  };
  return h('div', { className: 'scroll' }, h('table', {},
    h('thead', {}, h('tr', {}, headings.map((heading) => cell('th', heading)))),
    h('tbody', {}, rows.map((row) => (row instanceof Node ? row : h('tr', {}, row.map((content) => cell('td', content))))))));
}

/** A table cell that lines up with other numbers. */
export const number = (n) => ({ number: typeof n === 'number' ? count(n) : n });

const RESULTS = { PASS: ['good', 'Pass'], EDIT: ['bad', 'Edit'], NO_TABLE_VERSION: ['warn', 'No table version'] };

export function resultBadge(result) {
  const [style, name] = RESULTS[result];
  return h('span', { className: `badge ${style}` }, name);
}

/** The lines of a claim with their results, edits and trace. */
export function claimTable(claim) {
  return table(['Line', 'Date of service', 'Code', 'Modifiers', number('Units'), number('Paid'), 'Result', 'Rules'],
    claim.lines.map((line) => [
      String(line.line_no), h('span', { className: 'date' }, line.dos), h('code', {}, line.hcpcs), line.modifiers.replaceAll(',', ', '), number(line.units),
      number(money(line.paid)), resultBadge(line.result), h('ul', { className: 'plain' }, ruleItems(line)),
    ]));
}

function ruleItems(line) {
  const fired = line.edits.map((edit) => h('li', {}, h('code', {}, edit.rule_id), ' ',
    h('span', { className: 'badge bad' }, 'fired'), ` ${edit.table_version ?? 'custom rule'}`,
    h('div', { className: 'hint' }, edit.detail + (edit.group_id ? `. Group ${edit.group_id}` : ''))));
  const others = line.trace.filter((entry) => entry.outcome !== 'FIRED').map((entry) => h('li', {},
    h('code', {}, entry.rule_id), ' ',
    h('span', { className: 'badge quiet' }, entry.outcome === 'BYPASSED' ? 'bypassed' : 'within limit'),
    ` ${entry.table_version}`, h('div', { className: 'hint' }, entry.reason)));
  const all = [...fired, ...others];
  if (all.length === 0) {
    all.push(h('li', { className: 'hint' }, line.result === 'NO_TABLE_VERSION'
      ? 'No tables are loaded for this quarter' : 'No rule applies'));
  }
  return all;
}
