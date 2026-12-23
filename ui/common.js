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
  element.append(...present(children));
  return element;
}

export function show(container, ...children) {
  container.replaceChildren(...present(children));
}

const present = (children) => children.flat(Infinity).filter((child) => child !== null && child !== undefined);

export function svg(tag, attributes, ...children) {
  const element = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [name, value] of Object.entries(attributes)) {
    element.setAttribute(name, value);
  }
  element.append(...children);
  return element;
}

/** One of the icons in index.html. */
export const icon = (name) => svg('svg', { class: 'icon', 'aria-hidden': 'true' }, svg('use', { href: `#i-${name}` }));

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
  if (!(error instanceof ApiError || error instanceof TypeError)) {
    console.error(error);
  }
  const texts = error instanceof ApiError ? error.problems : ['The engine does not answer.'];
  return h('div', { className: 'problem', role: 'alert' }, icon('alert'), h('ul', {}, texts.map((text) => h('li', {}, text))));
}

export const count = (n) => Number(n).toLocaleString('en-US');
export const money = (n) => Number(n).toLocaleString('en-US', { style: 'currency', currency: 'USD' });
export const plural = (n, word) => `${count(n)} ${word}${n === 1 ? '' : 's'}`;
export const claimType = (type) => ({ PRA: 'Practitioner', OPH: 'Outpatient hospital' })[type];

export const claimTypeSelect = () => h('select', {}, ['PRA', 'OPH'].map((value) => h('option', { value }, claimType(value))));

/** Fills a select, and keeps the choice if it is still there. Leaves it alone when nothing changed, because it may be open. */
export function fill(select, values, preferred) {
  if (String([...select.options].map((option) => option.value)) === String(values)) {
    return;
  }
  const wanted = values.includes(select.value) ? select.value : preferred;
  show(select, values.map((value) => h('option', { value, selected: value === wanted }, value)));
}

export const field = (name, control, width = '') => h('label', { className: width }, name, control);

/** @param style '', good, bad, warn or bypass */
export const pill = (style, text, iconName) => h('span', { className: `pill ${style}` }, iconName ? icon(iconName) : null, text);

export const codePill = (style, text) => h('span', { className: `pill code ${style}` }, text);

export const empty = (text, iconName = 'info') => h('div', { className: 'empty' }, icon(iconName), text);

/** Links to the parts of a view. `current` is the address of the open one. */
export function tabs(name, links, current) {
  return h('nav', { className: 'tabs', 'aria-label': name }, Object.entries(links).map(([address, text]) =>
    h('a', { href: address, ...(address === current ? { 'aria-current': 'page' } : {}) }, text)));
}

/**
 * Headings are texts, or right('text') for a column of numbers. The first cell of each row names the row.
 * @param rows arrays of cells, or finished tr elements
 */
export function table(headings, rows, style = '') {
  const cell = (tag, content, scope) => {
    const isRight = content?.right !== undefined;
    return h(tag, { className: isRight ? 'right' : '', ...(scope ? { scope } : {}) }, (isRight ? content.right : content) ?? '');
  };
  return h('table', { className: style },
    h('thead', {}, h('tr', {}, headings.map((heading) => cell('th', heading, 'col')))),
    h('tbody', {}, rows.map((row) => (row instanceof Node ? row
      : h('tr', {}, row.map((content, i) => (i === 0 ? cell('th', content, 'row') : cell('td', content))))))));
}

export const right = (content) => ({ right: typeof content === 'number' ? count(content) : content });

/** A bar that is `part` of `whole` long. */
export function track(part, whole, style = '') {
  const bar = h('i', { className: style });
  bar.style.width = part ? `max(4px, ${100 * part / whole}%)` : '0';
  return h('span', { className: 'track', 'aria-hidden': 'true' }, bar);
}
