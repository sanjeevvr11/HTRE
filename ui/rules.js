// Rule editor: plain language, JSON, checks with witness claims, impact, and versions.
import { act, ApiError, count, fill, get, h, money, number, post, problems, show, table } from './common.js';

const EXAMPLES = ['flag 97110 above 4 units', 'deny 97110 to 97140 above 5 units for practitioners',
  'deny 97140 with 97530 unless modifier 59 from April 1, 2026'];
const DEMO_EXAMPLES = ['flag X4001 above 2 units', 'deny X4001 to X4004 above 3 units for practitioners',
  'deny X1003 with X1001 unless modifier 59 from April 1, 2026'];
const FINDINGS = {
  CONFLICT: ['bad', 'Conflict'], UNREACHABLE: ['bad', 'Never fires'], DUPLICATE: ['warn', 'Duplicate'], COVERED: ['warn', 'Already covered'], OVERLAP: ['', 'Overlap'],
};
const STATUS = { DRAFT: ['quiet', 'draft'], ACTIVE: ['good', 'active'], RETIRED: ['quiet', 'retired'] };

const text = h('textarea', { rows: 2, id: 'rule-text' });
const examples = h('div', { className: 'row gap' });
const draft = h('button', { className: 'primary' }, 'Draft rule');
const drafted = h('div', { className: 'gap' });
const json = h('textarea', { rows: 14, className: 'code', id: 'rule-json', spellcheck: false });
const check = h('button', {}, 'Check');
const file = h('select');
const simulate = h('button', {}, 'Simulate');
const save = h('button', {}, 'Save draft');
const publish = h('button', { className: 'primary' }, 'Save and publish');
const findings = h('div', { className: 'gap' });
const impact = h('div', { className: 'gap' });
const saved = h('div', { className: 'gap' });
const list = h('div');

let request = null; // the plain-language text behind the rule in the editor
let ready = false;
let refresh;

export function build(section, refreshStatus) {
  refresh = refreshStatus;
  show(section, h('div', { className: 'columns wide-left' },
    h('div', {},
      h('div', { className: 'panel' }, h('h2', {}, '1. Describe the rule'), text, examples, h('div', { className: 'row gap' }, draft), drafted),
      h('div', { className: 'panel' }, h('h2', {}, '2. Review it'),
        h('p', { className: 'hint' }, 'Read the draft before you go on. You can change every field.'), json,
        h('div', { className: 'row gap' }, check), findings),
      h('div', { className: 'panel' }, h('h2', {}, '3. See what it would do'),
        h('div', { className: 'row' }, h('label', {}, 'Claim file', file), simulate), impact),
      h('div', { className: 'panel' }, h('h2', {}, '4. Save it'),
        h('p', { className: 'hint' }, 'Every save adds a version. A published rule runs from the next claim on, also in a running stream.'),
        h('div', { className: 'row' }, save, publish), saved)),
    h('div', { className: 'panel' }, h('h2', {}, 'Rules'), list)));

  text.setAttribute('aria-label', 'Rule in plain language');
  json.setAttribute('aria-label', 'Rule as JSON');
  draft.addEventListener('click', () => act(draft, drafted, async () => {
    show(drafted, h('p', { className: 'hint' }, 'Drafting ...'));
    const result = await post('/api/rules/draft', { text: text.value });
    request = text.value;
    edit(result.rule);
    show(drafted, h('p', {}, result.source === 'OLLAMA' ? 'Drafted by the local language model.' : `Drafted from fixed phrases, because: ${result.note}.`));
    showFindings(result.findings);
  }));
  json.addEventListener('input', clearResults);
  check.addEventListener('click', () => act(check, findings, async () => {
    showFindings((await post('/api/rules/check', { rule: rule() })).findings);
  }));
  simulate.addEventListener('click', () => act(simulate, impact, async () => {
    show(impact, h('p', { className: 'hint' }, 'Checking the claims ...'));
    showImpact(await post('/api/rules/simulate', { rule: rule(), file: file.value }));
  }));
  save.addEventListener('click', () => act(save, saved, async () => {
    const version = await post('/api/rules', { rule: rule(), text: request });
    show(saved, h('p', {}, `Saved ${version.rule.id} v${version.version} as a draft.`));
    await loadRules();
  }));
  publish.addEventListener('click', () => act(publish, saved, async () => {
    const version = await post('/api/rules', { rule: rule(), text: request });
    await post('/api/rules/publish', { id: version.rule.id, version: version.version });
    show(saved, h('p', {}, `${version.rule.id} v${version.version} is active.`));
    await Promise.all([loadRules(), refresh()]);
  }));
}

export function update(status) {
  fill(file, status.files, status.files[0]);
  if (!ready) {
    ready = true;
    const texts = status.demo ? DEMO_EXAMPLES : EXAMPLES;
    text.placeholder = `For example: ${texts[0]}`;
    show(examples, h('span', { className: 'hint' }, 'Examples:'),
      texts.map((example) => h('button', { className: 'chip', onclick: () => { text.value = example; } }, example)));
    loadRules();
  }
}

function rule() {
  try {
    return JSON.parse(json.value);
  } catch (error) {
    throw new ApiError([json.value.trim() ? `This is not valid JSON: ${error.message}` : 'Describe a rule or write one as JSON first.']);
  }
}

function edit(newRule) {
  json.value = JSON.stringify(newRule, null, 2);
  clearResults();
}

/** What was found out about the rule no longer holds once it changes. */
function clearResults() {
  show(findings);
  show(impact);
  show(saved);
}

function claimLines(claim) {
  return table(['Line', 'Date of service', 'Code', 'Modifiers', number('Units')], claim.lines.map((line) => [
    String(line.line_no), h('span', { className: 'date' }, line.dos), h('code', {}, line.hcpcs), line.modifiers.replaceAll(',', ', '), number(line.units)]));
}

function showFindings(all) {
  if (all.length === 0) {
    show(findings, h('p', {}, h('span', { className: 'badge good' }, 'No problems'), ' It does not clash with any other rule.'));
    return;
  }
  show(findings, all.map((finding) => {
    const [style, name] = FINDINGS[finding.kind];
    return h('div', { className: `finding ${style}` },
      h('p', {}, h('span', { className: `badge ${style}` }, name), ` ${finding.explanation}`),
      finding.witness ? [h('p', { className: 'hint' }, `Smallest claim that triggers both on line 1 (${finding.witness.claim_type}):`), claimLines(finding.witness)] : null);
  }));
}

function showImpact(result) {
  const share = (part, whole) => (whole ? ` (${(100 * part / whole).toFixed(2)}%)` : '');
  show(impact,
    table(['', number('Hit'), number('Checked')], [
      ['Lines', number(count(result.lines_hit) + share(result.lines_hit, result.lines)), number(result.lines)],
      ['Claims', number(count(result.claims_hit) + share(result.claims_hit, result.claims)), number(result.claims)],
      ['Paid for the lines hit', number(money(result.paid)), '']]),
    result.examples.length ? [h('h3', {}, 'Examples'),
      table(['Claim', 'Line', 'Code', number('Units'), number('Paid')], result.examples.map((line) => [
        line.claim_id, String(line.line_no), h('code', {}, line.hcpcs), number(line.units), number(money(line.paid))]))] : null);
}

async function loadRules() {
  try {
    const rules = await get('/api/rules');
    show(list, rules.length ? rules.map(ruleEntry) : h('p', { className: 'hint' }, 'There are no rules yet.'));
  } catch (error) {
    show(list, problems(error));
  }
}

function ruleEntry(entry) {
  const output = h('div');
  const button = (label, action) => {
    const element = h('button', { className: 'chip' }, label);
    element.addEventListener('click', () => act(element, output, action));
    return element;
  };
  const change = (path, body) => async () => {
    await post(path, body);
    await Promise.all([loadRules(), refresh()]);
  };
  return h('div', { className: 'rule' },
    h('strong', {}, entry.id),
    [...entry.versions].reverse().map((version) => {
      const [style, name] = STATUS[version.status];
      return h('div', { className: 'version' }, `v${version.version}`, h('span', { className: `badge ${style}` }, name),
        h('span', { className: 'grow' }, `${version.rule.action}: ${version.rule.message}`),
        button('Edit', async () => {
          request = version.text;
          text.value = version.text ?? '';
          show(drafted);
          edit(version.rule);
          json.focus();
        }),
        version.status === 'ACTIVE' ? button('Retire', change('/api/rules/retire', { id: entry.id }))
          : button('Publish', change('/api/rules/publish', { id: entry.id, version: version.version })));
    }), output);
}
