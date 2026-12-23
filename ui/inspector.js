// Claim inspector: look up a claim, or type one, and see every rule that was checked.
import { act, claimTable, fill, get, h, post, problems, show } from './common.js';

const file = h('select');
const claimId = h('input', { placeholder: 'Claim number', size: 22 });
const find = h('button', { className: 'primary' }, 'Look up');
const examples = h('div', { className: 'row gap' });
const found = h('div', { className: 'gap' });
const type = h('select', {}, h('option', { value: 'PRA' }, 'Practitioner (PRA)'), h('option', { value: 'OPH' }, 'Outpatient hospital (OPH)'));
const lines = h('div');
const add = h('button', {}, 'Add line');
const check = h('button', { className: 'primary' }, 'Check claim');
const checked = h('div', { className: 'gap' });

let ready = false;

export function build(section) {
  show(section,
    h('div', { className: 'panel' }, h('h2', {}, 'Look up a claim'),
      h('form', { className: 'row', onsubmit: (event) => { event.preventDefault(); lookUp(); } },
        h('label', {}, 'Claim file', file), h('label', {}, 'Claim number', claimId), find),
      examples, found),
    h('div', { className: 'panel' }, h('h2', {}, 'Try your own claim'),
      h('p', { className: 'hint' }, 'Lines with the same date belong together. Separate modifiers with a comma.'),
      h('label', { className: 'row' }, 'Claim type', type), h('div', { className: 'gap' }, lines),
      h('div', { className: 'row gap' }, add, check), checked));
  add.addEventListener('click', () => addLine());
  check.addEventListener('click', () => act(check, checked, async () => {
    const claim = { claim_type: type.value, lines: [...lines.children].map((row) => row.read()) };
    show(checked, claimTable(await post('/api/claims/check', claim)));
  }));
  file.addEventListener('change', findExamples);
  window.addEventListener('hashchange', openFromAddress);
}

export function update(status) {
  fill(file, status.files, status.files[0]);
  if (!ready) {
    ready = true;
    const date = `${status.quarters_in_use.at(-1).slice(0, 4)}-02-01`;
    const [first, second] = status.demo ? ['X1001', 'X1002'] : ['97150', '97110'];
    addLine({ hcpcs: first, dos: date, modifiers: '', units: 1 });
    addLine({ hcpcs: second, dos: date, modifiers: '', units: 1 });
    findExamples();
    openFromAddress();
  }
}

/** Other views link to a claim with #inspector/FILE/CLAIM. */
function openFromAddress() {
  const [view, name, id] = location.hash.slice(1).split('/').map(decodeURIComponent);
  if (view === 'inspector' && id && ready) {
    file.value = name;
    claimId.value = id;
    lookUp();
  }
}

function lookUp() {
  return act(find, found, async () => {
    const claim = await get('/api/claims', { file: file.value, id: claimId.value.trim() });
    show(found,
      h('p', {}, h('strong', {}, `Claim ${claim.claim_id}`), `, ${claim.claim_type}, ${claim.lines.length} lines. Checked with the tables in use now. `,
        h('button', { className: 'link', onclick: () => copy(claim) }, 'Copy it below to change it')),
      claimTable(claim));
  });
}

async function findExamples() {
  try {
    const list = await get('/api/claims/examples', { file: file.value });
    show(examples, list.length ? h('span', { className: 'hint' }, 'Examples:') : null, list.map((example) => h('button', { className: 'chip', onclick: () => {
      claimId.value = example.claim_id;
      lookUp();
    } }, example.kind)));
  } catch (error) {
    show(examples, problems(error));
  }
}

function copy(claim) {
  type.value = claim.claim_type;
  show(lines);
  claim.lines.forEach(addLine);
  show(checked);
  check.scrollIntoView({ block: 'center' });
}

function addLine(line) {
  const last = lines.lastElementChild?.read();
  const values = line ?? { hcpcs: '', dos: last?.dos ?? '', modifiers: '', units: 1 };
  const hcpcs = h('input', { value: values.hcpcs, size: 8, maxLength: 5, className: 'code' });
  const dos = h('input', { type: 'date', value: values.dos });
  const modifiers = h('input', { value: values.modifiers, size: 12, className: 'code' });
  const units = h('input', { type: 'number', min: 1, value: values.units, className: 'number small' });
  const row = h('div', { className: 'row', role: 'group', 'aria-label': 'Claim line' },
    h('label', {}, 'Code', hcpcs), h('label', {}, 'Date of service', dos), h('label', {}, 'Modifiers', modifiers), h('label', {}, 'Units', units),
    h('button', { onclick: () => row.remove() }, 'Remove'));
  row.read = () => ({ hcpcs: hcpcs.value, dos: dos.value, modifiers: modifiers.value, units: Number(units.value) });
  lines.append(row);
}
