// Claim inspector: look up a claim, or type one, and see every rule that was checked.
import { act, claimType, claimTypeSelect, codePill, empty, field, fill, get, h, icon, money, pill, plural, post, problems, show, tabs } from './common.js';

const TABS = { '#inspector': 'Look up a claim', '#inspector/own': 'Try your own claim' };
/** What the home page shows as an example: more units than the limit. */
const HOME_EXAMPLE = 'MUE edit';

const file = h('select', { className: 'mono' });
const claimId = h('input', { className: 'mono', placeholder: 'Claim number' });
const find = h('button', { className: 'primary' }, 'Look up');
const examples = h('div', { className: 'examples' });
const found = h('div', { className: 'side-by answer', 'aria-live': 'polite' });
const type = claimTypeSelect();
const lines = h('div', { className: 'own-lines' });
const add = h('button', {}, icon('plus'), 'Add line');
const check = h('button', { className: 'primary' }, 'Check claim');
const checked = h('div', { className: 'side-by answer', 'aria-live': 'polite' });
const tabBar = h('div');

let ready = false;
let demo = false;
let tablesShown = ''; // the tables and rules that the claim on the page was checked with
let shownClaim = null;
let waitingFor = null; // the address to open once the first status is here

const lookUpPart = h('div', { className: 'split fill' },
  h('div', { className: 'panel w300' }, h('h2', {}, 'Find a claim'),
    h('form', { className: 'stack', onsubmit: (event) => { event.preventDefault(); lookUp(); } },
      field('Claim file', file), field('Claim number', claimId), find),
    h('h3', { className: 'small gap' }, 'Examples, one click'), examples),
  found);
const ownPart = h('div', { className: 'split fill' },
  h('div', { className: 'panel w580' }, h('h2', {}, 'Try your own claim'),
    h('p', { className: 'hint gap-small' }, 'Lines with the same date belong together. Separate modifiers with a comma.'),
    h('div', { className: 'gap' }, field('Claim type', type, 'w256')),
    lines, h('div', { className: 'row gap' }, add, check)),
  checked);

export function build(section) {
  show(section, tabBar, lookUpPart, ownPart);
  show(found, empty('Look up a claim number, or pick an example.', 'inspect'));
  show(checked, empty('Check the claim to see the result of each line.', 'inspect'));
  clearLines();
  add.addEventListener('click', () => addLine());
  check.addEventListener('click', () => act(check, checked, checkTyped));
  file.addEventListener('change', () => {
    shownClaim = null;
    findExamples();
  });
}

/** #inspector, #inspector/own, #inspector/example, or a link to a claim: #inspector/FILE/CLAIM. */
export function open(parts) {
  const own = parts[0] === 'own';
  show(tabBar, tabs('Claim inspector', TABS, own ? '#inspector/own' : '#inspector'));
  lookUpPart.hidden = own;
  ownPart.hidden = !own;
  if (!ready) {
    waitingFor = parts;
  } else if (parts.length === 2) {
    file.value = parts[0];
    claimId.value = parts[1];
    lookUp();
    findExamples();
  } else if (parts[0] === 'example') {
    findExamples(HOME_EXAMPLE);
  }
}

export function update(status) {
  demo = status.demo;
  fill(file, status.files, status.files[0]);
  const tables = String([status.quarters_in_use, status.custom_rules]);
  if (!ready) {
    ready = true;
    const date = `${status.quarters_in_use.at(-1).slice(0, 4)}-02-01`;
    const [first, second] = demo ? ['X1001', 'X1002'] : ['97150', '97110'];
    addLine({ hcpcs: first, dos: date, modifiers: '', units: 1 });
    addLine({ hcpcs: second, dos: date, modifiers: '', units: 1 });
    findExamples();
    if (waitingFor) {
      open(waitingFor);
    }
  } else if (tables !== tablesShown) {
    findExamples();
    if (shownClaim) {
      claimId.value = shownClaim;
      lookUp();
    }
  }
  tablesShown = tables;
}

function lookUp() {
  return act(find, found, async () => {
    shownClaim = null;
    const claim = await get('/api/claims', { file: file.value, id: claimId.value.trim() });
    shownClaim = claim.claim_id;
    show(found, answerHead(`Claim ${claim.claim_id}`, claim, dates(claim), h('button', { className: 'link', onclick: () => copy(claim) },
      'Copy into Try your own claim', icon('right'))), claimLines(claim));
  });
}

/** Shows the example buttons, and opens the one of this kind if there is one. */
async function findExamples(openKind) {
  try {
    const list = await get('/api/claims/examples', { file: file.value });
    const openExample = (example) => {
      claimId.value = example.claim_id;
      lookUp();
    };
    show(examples, list.map((example) => h('button', { onclick: () => openExample(example) }, example.kind, icon('right'))));
    const wanted = list.find((example) => example.kind === openKind);
    if (wanted) {
      openExample(wanted);
    }
  } catch (error) {
    show(examples, problems(error));
  }
}

async function checkTyped() {
  const claim = { claim_type: type.value, lines: typedLines() };
  const result = await post('/api/claims/check', claim);
  show(checked, answerHead('Result', result, 'a typed claim has no paid amount'), claimLines(result, true));
  const tip = await bypassTip(claim, result);
  if (tip) {
    checked.append(tip);
  }
}

/** Tries modifier 59 on the first line with a PTP edit, and says so only if it really bypasses the edit. */
async function bypassTip(claim, result) {
  const index = result.lines.findIndex((line) => line.edits.some((edit) => edit.edit_type === 'PTP'));
  if (index < 0) {
    return null;
  }
  const { rule_id: rule } = result.lines[index].edits.find((edit) => edit.edit_type === 'PTP');
  const changed = claim.lines.map((line, i) => (i === index ? { ...line, modifiers: [line.modifiers, '59'].filter(Boolean).join(',') } : line));
  try {
    const other = await post('/api/claims/check', { ...claim, lines: changed });
    const works = other.lines[index].trace.some((entry) => entry.rule_id === rule && entry.outcome === 'BYPASSED');
    return works ? h('p', { className: 'tip' }, icon('pulse'), h('span', {}, 'Add modifier ', h('strong', {}, '59'), ` to line ${index + 1}, and this PTP edit is `, h('em', {}, 'bypassed'), '.')) : null;
  } catch {
    return null; // a line can already have four modifiers
  }
}

// --- Results

function dates(claim) {
  const all = [...new Set(claim.lines.map((line) => line.dos))];
  return all.length === 1 ? `date of service ${all[0]}` : plural(all.length, 'date') + ' of service';
}

function answerHead(title, claim, more, button) {
  return h('div', { className: 'answer-head' },
    h('div', {}, h('h2', { className: 'title' }, title),
      h('p', { className: 'hint' }, `${claimType(claim.claim_type)} · ${plural(claim.lines.length, 'line')} · ${more}`)),
    button);
}

const OUTCOMES = {
  FIRED: ['bad', 'Fired', 'alert'], BYPASSED: ['bypass', 'Bypassed', 'pulse'], WITHIN_LIMIT: ['', 'Within limit', 'check'],
};
const RESULTS = { PASS: ['good', 'Pass', 'check'], EDIT: ['bad', 'Edit', 'alert'], NO_TABLE_VERSION: ['', 'No table version', 'minus'] };

function claimLines(claim, typed = false) {
  const severalDates = new Set(claim.lines.map((line) => line.dos)).size > 1;
  return claim.lines.map((line) => {
    const rules = rulesOf(line, claim);
    const kinds = [...new Set(rules.map((rule) => rule.outcome))];
    const single = rules.length === 1;
    const style = line.result === 'EDIT' ? 'edit' : rules.length === 0 ? 'none' : '';
    return h('article', { className: `claim-line ${style}` },
      h('div', { className: 'line-head' }, pill(...RESULTS[line.result]), kinds.map((kind) => pill(...OUTCOMES[kind])),
        h('span', { className: 'small' }, `Line ${line.line_no}`), h('span', { className: 'code-name' }, line.hcpcs),
        line.modifiers ? line.modifiers.split(',').map((modifier) => codePill('', modifier)) : null,
        h('span', {}, plural(line.units, 'unit')), typed ? null : h('span', { className: 'hint' }, money(line.paid)),
        severalDates ? h('span', { className: 'hint' }, line.dos) : null,
        single && !typed ? h('code', { className: 'at-end' }, rules[0].id)
          : rules.length === 0 ? h('span', { className: 'hint at-end' }, line.result === 'NO_TABLE_VERSION' ? 'No tables are loaded for this quarter' : 'No rule applies') : null),
      single && typed ? h('div', { className: 'line-head gap-small' }, h('code', {}, rules[0].id), codePill('', rules[0].version ? `table ${rules[0].version}` : 'custom rule')) : null,
      rules.map((rule) => h('p', { className: 'reason' }, single && typed ? `${OUTCOMES[rule.outcome][1]}: ${rule.text}` : [single ? null : [h('code', {}, rule.id), ' · '],
        h('span', { className: 'mono' }, rule.version ?? 'custom rule'), ` · ${OUTCOMES[rule.outcome][1]}: ${rule.text}`])));
  });
}

/** Every rule that was checked on a line. The ones that fired come first. */
function rulesOf(line, claim) {
  const fired = line.edits.map((edit) => {
    const together = edit.group_id ? claim.lines.filter((other) => other !== line && other.edits.some((e) => e.group_id === edit.group_id)) : [];
    return { id: edit.rule_id, version: edit.table_version, outcome: 'FIRED',
      text: edit.detail + (together.length ? `. Counted together with line ${together.map((other) => other.line_no).join(', ')}` : '') };
  });
  const others = line.trace.filter((entry) => entry.outcome !== 'FIRED')
    .map((entry) => ({ id: entry.rule_id, version: entry.table_version, outcome: entry.outcome, text: entry.reason }));
  return [...fired, ...others];
}

// --- Your own claim

function clearLines() {
  show(lines, h('div', { className: 'own-line names', 'aria-hidden': 'true' },
    ['Code', 'Date of service', 'Modifiers', 'Units'].map((name) => h('span', {}, name))));
}

const rows = () => [...lines.children].slice(1);
const typedLines = () => rows().map((row) => row.read());

function copy(claim) {
  type.value = claim.claim_type;
  clearLines();
  claim.lines.forEach(addLine);
  show(checked, empty('Change the claim and check it.', 'inspect'));
  location.hash = 'inspector/own';
}

function addLine(line) {
  const last = rows().at(-1)?.read();
  const values = line ?? { hcpcs: '', dos: last?.dos ?? '', modifiers: '', units: 1 };
  const hcpcs = h('input', { value: values.hcpcs, maxLength: 5, className: 'mono', 'aria-label': 'Code' });
  const dos = h('input', { type: 'date', value: values.dos, 'aria-label': 'Date of service' });
  const modifiers = h('input', { value: values.modifiers, placeholder: 'none', className: 'mono', 'aria-label': 'Modifiers' });
  const units = h('input', { type: 'number', min: 1, value: values.units, className: 'mono', 'aria-label': 'Units' });
  const row = h('div', { className: 'own-line', role: 'group', 'aria-label': 'Claim line' }, hcpcs, dos, modifiers, units,
    h('button', { 'aria-label': 'Remove this line', onclick: () => row.remove() }, icon('x')));
  row.read = () => ({ hcpcs: hcpcs.value, dos: dos.value, modifiers: modifiers.value, units: Number(units.value) });
  lines.append(row);
}
