// Rule editor: describe a rule in plain words, review it with witness claims, simulate it, and publish it.
import { act, ApiError, claimType, count, empty, field, fill, get, h, icon, money, pill, plural, post, problems, right, show, table, tabs } from './common.js';

const TABS = { '#rules': 'New rule', '#rules/saved': 'Saved rules' };
const DRAFTED = { GEMINI: 'by Gemini', OLLAMA: 'by the local language model', TEMPLATE: 'from fixed phrases' };
const STEPS = ['Describe', 'Review', 'Simulate', 'Publish'];
const EXAMPLES = ['flag 97110 above 4 units', 'deny 97110 to 97140 above 5 units for practitioners',
  'deny 97140 with 97530 unless modifier 59 from April 1, 2026'];
const DEMO_EXAMPLES = ['flag X4001 above 2 units', 'deny X4001 to X4004 above 3 units for practitioners',
  'deny X1003 with X1001 unless modifier 59 from April 1, 2026'];
const NO_PROBLEMS = ['good', 'No problems', 'check'];
const FINDINGS = {
  CONFLICT: ['bad', 'Conflict', 'alert'], UNREACHABLE: ['bad', 'Never fires', 'alert'], DUPLICATE: ['warn', 'Duplicate'], COVERED: ['warn', 'Already covered'],
  OVERLAP: ['', 'Overlap', 'info'],
};
const STATUS = { DRAFT: ['', 'draft'], ACTIVE: ['good', 'active', 'check'], RETIRED: ['', 'retired', 'minus'] };
const ACTIONS = { FLAG: ['warn', 'FLAG', 'alert'], DENY: ['bad', 'DENY', 'x'] };
const SHOWN_EXAMPLES = 4;

let step = 1;
let current = null; // the rule in the editor
let request = null; // the plain words behind it
let sourceNote = null; // how it was drafted
let findings = null;
let impact = null;
let saved = null; // the version that was saved last, if the rule did not change since
let history = []; // all saved rules
let ready = false;
let refresh;

const tabBar = h('div');
const steps = h('nav', { className: 'steps', 'aria-label': 'Steps' });
const body = h('div', { className: 'split fill' });
const newPart = [steps, body];
const savedList = h('div', { className: 'gap-small' });
const savedMessage = h('div', { className: 'message gap-small' });
const savedPart = h('div', { className: 'split fill', hidden: true },
  h('div', { className: 'panel' },
    h('div', { className: 'row' }, h('h2', { className: 'large' }, 'Saved rules'), h('span', { className: 'push' }),
      h('button', { className: 'primary', onclick: startNew }, icon('plus'), 'New rule')),
    savedMessage, savedList),
  h('div', { className: 'panel w340 states' }, h('h2', {}, 'Version states'),
    [['DRAFT', 'Saved, not checking claims. You can publish it.'], ['ACTIVE', 'Checks every new claim. You can retire it.'], ['RETIRED', 'Stopped. You can publish it again.']]
      .map(([status, text]) => h('div', {}, pill(...STATUS[status]), h('p', {}, text))),
    h('p', { className: 'hint gap' }, 'Every save adds a version, so older versions stay in the list.')));

// These keep their content while the steps change.
const text = h('textarea', { spellcheck: false });
const phrases = h('div', { className: 'phrases' });
const file = h('select', { className: 'mono' });

export function build(section, refreshStatus) {
  refresh = refreshStatus;
  show(section, tabBar, newPart, savedPart);
  text.addEventListener('keydown', (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      body.querySelector('.draft')?.click();
    }
  });
  showStep();
}

export function open([part]) {
  const isSaved = part === 'saved';
  show(tabBar, tabs('Rule editor', TABS, isSaved ? '#rules/saved' : '#rules'));
  newPart.forEach((element) => { element.hidden = isSaved; });
  savedPart.hidden = !isSaved;
  loadRules();
}

export function update(status) {
  fill(file, status.files, status.files[0]);
  if (!ready) {
    ready = true;
    const texts = status.demo ? DEMO_EXAMPLES : EXAMPLES;
    text.placeholder = `For example: ${texts[0]}`;
    show(phrases, texts.map((example) => h('button', { onclick: () => {
      text.value = example;
      text.focus();
    } }, example)));
  }
}

function startNew() {
  setRule(null, null, null);
  text.value = '';
  step = 1;
  showStep();
  location.hash = 'rules';
}

/** Puts a rule into the editor. What was found out about the old one no longer holds. */
function setRule(rule, words, note) {
  current = rule;
  request = words;
  sourceNote = note;
  findings = null;
  impact = null;
  saved = null;
}

function goTo(next) {
  step = next;
  showStep();
}

function showStep() {
  showSteps();
  [describe, review, simulate, publish][step - 1]();
}

function showSteps() {
  show(steps, STEPS.flatMap((name, i) => {
    const number = i + 1;
    const done = number < step;
    const button = h('button', { className: done ? 'done' : number === step ? 'now' : '', disabled: number > 1 && !current, onclick: () => goTo(number) },
      h('b', {}, done ? icon('check') : String(number)), name, done ? h('span', { className: 'small' }, 'done') : null);
    if (number === step) {
      button.setAttribute('aria-current', 'step');
    }
    return i === STEPS.length - 1 ? [button] : [button, h('i')];
  }));
}

const back = (to) => h('button', { onclick: () => goTo(to) }, icon('left'), 'Back');

// --- 1. Describe

function describe() {
  const message = h('div', { className: 'message gap' });
  const draft = h('button', { className: 'primary draft' }, 'Draft rule', icon('right'));
  draft.addEventListener('click', () => act(draft, message, async () => {
    show(message, h('p', { className: 'hint' }, 'Drafting ...'));
    const words = text.value;
    const result = await post('/api/rules/draft', { text: words });
    setRule(result.rule, words, { good: result.source !== 'TEMPLATE',
      text: `Drafted ${DRAFTED[result.source]}${result.note ? `, because ${result.note}` : ''}.` });
    findings = result.findings;
    await loadRules();
    goTo(2);
  }));
  show(body,
    h('div', { className: 'panel describe' }, h('label', {}, 'Describe the rule in plain words', text),
      h('h3', { className: 'small gap' }, 'Examples, one click'), phrases,
      h('div', { className: 'row gap' }, draft, h('span', { className: 'hint' }, 'A request starts with ', h('strong', {}, 'flag'), ' or ', h('strong', {}, 'deny'), '.')),
      h('p', { className: 'hint gap' }, 'Do not enter patient data. If a Gemini key is set, this text goes to Google.'), message),
    h('div', { className: 'panel w380' }, h('h2', {}, 'A rule can check'),
      h('ul', { className: 'can-check gap-small' }, ['Codes', 'Together with codes', 'More or fewer units than', 'Has a modifier', 'Has none of these modifiers', 'Claim type', 'Date from, date to']
        .map((name) => h('li', {}, icon('check'), name))),
      h('p', { className: 'then' }, 'Then it does', pill(...ACTIONS.FLAG), h('span', { className: 'hint' }, 'or'), pill(...ACTIONS.DENY))));
}

// --- 2. Review

function review() {
  let asJson = false;
  const json = h('textarea', { className: 'rule-json', spellcheck: false, 'aria-label': 'Rule as JSON', value: JSON.stringify(current, null, 2) });
  const content = h('div', { className: 'column fill' });
  const results = h('div', { className: 'panel column', 'aria-live': 'polite' });
  const check = h('button', { className: 'outline' }, 'Check');
  const next = h('button', { className: 'primary' }, 'Simulate', icon('right'));
  const card = h('button', { onclick: () => switchTo(false) }, 'Card');
  const code = h('button', { onclick: () => switchTo(true) }, 'JSON');
  const name = h('span', { className: 'rule-id' });

  const read = () => {
    let rule;
    try {
      rule = JSON.parse(json.value);
    } catch (error) {
      throw new ApiError([`This is not valid JSON: ${error.message}`]);
    }
    if (typeof rule !== 'object' || rule === null) {
      throw new ApiError(['A rule starts with { and ends with }.']);
    }
    return rule;
  };
  /** Takes over what is in the JSON box, but only if the engine accepts it. */
  const runCheck = async () => {
    const rule = read();
    const changed = JSON.stringify(rule) !== JSON.stringify(current);
    if (changed || !findings) {
      const checked = await post('/api/rules/check', { rule });
      if (changed) {
        setRule(rule, request, null);
      }
      findings = checked.findings;
    }
    showSteps();
    showFindings(results);
  };
  /** The card can only show a rule that the engine accepts. */
  async function switchTo(wantsJson) {
    try {
      if (!wantsJson) {
        await runCheck();
      }
      asJson = wantsJson;
    } catch (error) {
      asJson = true;
      show(results, problems(error));
    }
    showContent();
  }
  function showContent() {
    card.setAttribute('aria-pressed', String(!asJson));
    code.setAttribute('aria-pressed', String(asJson));
    name.textContent = current.id;
    show(content, sourceNote ? h('p', { className: `source-note ${sourceNote.good ? 'good' : ''}` }, icon('info'), sourceNote.text) : null,
      asJson ? json : facts(current, true));
  }

  json.addEventListener('input', () => {
    show(results, empty('The rule changed. Check it again.'));
    [...steps.querySelectorAll('button')].slice(2).forEach((button) => { button.disabled = true; });
  });
  check.addEventListener('click', () => act(check, results, async () => {
    await runCheck();
    showContent();
  }));
  next.addEventListener('click', () => act(next, results, async () => {
    await runCheck();
    goTo(3);
  }));
  show(body,
    h('div', { className: 'panel w460 column' },
      h('div', { className: 'row' }, name, pill(...STATUS.DRAFT), h('div', { className: 'switch', role: 'group', 'aria-label': 'View' }, card, code)),
      content, h('div', { className: 'row bottom' }, back(1), check, h('span', { className: 'push' }), next)),
    results);
  showContent();
  if (findings) {
    showFindings(results);
  } else {
    act(check, results, runCheck);
  }
}

const codes = (list) => list.map((item) => item.replace('-', ' to ')).join(', ');

/** The conditions of a rule as [name, value]. */
function conditions(when) {
  const units = [when.units_gt === undefined ? null : `More than ${when.units_gt}`, when.units_lt === undefined ? null : `Fewer than ${when.units_lt}`].filter(Boolean);
  return [
    ['Codes', when.hcpcs_in && h('code', {}, codes(when.hcpcs_in))],
    ['Together with', when.with_hcpcs_in && h('code', {}, codes(when.with_hcpcs_in))],
    ['Units', units.length ? units.join(', ').replace(', Fewer', ', fewer') : undefined],
    ['Has a modifier', when.modifiers_any && h('code', {}, when.modifiers_any.join(' or '))],
    ['Has no modifier', when.modifiers_none && h('code', {}, when.modifiers_none.join(', '))],
    ['Claim type', when.claim_type && claimType(when.claim_type)],
    ['Date from', when.dos_from],
    ['Date to', when.dos_to],
  ].filter(([, value]) => value !== undefined);
}

function facts(rule, withMessage) {
  const all = [...conditions(rule.when), ['Action', pill(...ACTIONS[rule.action])], ...(withMessage ? [['Message', rule.message]] : [])];
  return h('dl', { className: 'facts' }, all.map(([name, value]) => h('div', {}, h('dt', {}, name), h('dd', {}, value))));
}

/** The same conditions in one line. */
function inWords({ when }) {
  const parts = [
    when.hcpcs_in && `code ${codes(when.hcpcs_in)}`,
    when.with_hcpcs_in && `together with ${codes(when.with_hcpcs_in)}`,
    when.units_gt !== undefined && `more than ${plural(when.units_gt, 'unit')}`,
    when.units_lt !== undefined && `fewer than ${plural(when.units_lt, 'unit')}`,
    when.modifiers_any && `with modifier ${when.modifiers_any.join(' or ')}`,
    when.modifiers_none && `without modifier ${when.modifiers_none.join(', ')}`,
    when.claim_type && claimType(when.claim_type).toLowerCase(),
    when.dos_from && `from ${when.dos_from}`,
    when.dos_to && `until ${when.dos_to}`,
  ].filter(Boolean).join(', ');
  return capital(parts);
}

const capital = (words) => words.charAt(0).toUpperCase() + words.slice(1);

/** The version of another rule that a check compares with: the active one, or else the latest. */
function comparedVersion(id) {
  const rule = history.find((entry) => entry.id === id);
  return rule?.versions.find((version) => version.status === 'ACTIVE') ?? rule?.versions.at(-1);
}

function showFindings(place) {
  const shown = new Set(findings.map((finding) => finding.kind));
  const others = [...(findings.length ? [NO_PROBLEMS] : []), ...Object.keys(FINDINGS).filter((kind) => !shown.has(kind)).map((kind) => FINDINGS[kind])];
  show(place,
    findings.length ? findings.map(showFinding)
      : h('div', { className: 'finding-head' }, pill(...NO_PROBLEMS), 'It does not clash with any other rule.'),
    h('div', { className: 'also' }, h('span', { className: 'small' }, 'Other possible results'), others.map((look) => pill(...look))));
}

function showFinding(finding) {
  const other = finding.other_id ? comparedVersion(finding.other_id) : null;
  const side = (rule, note) => h('div', {},
    h('div', { className: 'row' }, h('span', { className: 'rule-id' }, rule.id), pill(...ACTIONS[rule.action]), h('span', { className: 'small' }, note)), h('p', {}, inWords(rule)));
  const { witness } = finding;
  return h('section', { className: 'finding' },
    h('div', { className: 'finding-head' }, pill(...FINDINGS[finding.kind]), capital(finding.explanation)),
    other ? h('div', { className: 'versus' }, side(current, 'this draft'), 'vs', side(other.rule, `v${other.version} ${STATUS[other.status][1]}`)) : null,
    witness ? [h('h3', {}, 'Smallest claim that triggers both'),
      h('p', { className: 'hint' }, `${claimType(witness.claim_type)} claim, ${plural(witness.lines.length, 'line')}. Both rules hit line 1.`),
      table(['Line', 'Date of service', 'Code', 'Modifiers', right('Units')], witness.lines.map((line) => [
        String(line.line_no), h('span', { className: 'mono' }, line.dos), h('code', {}, line.hcpcs), line.modifiers ? line.modifiers.replaceAll(',', ', ') : 'none', right(line.units)]))] : null);
}

// --- 3. Simulate

function simulate() {
  const output = h('div', { className: 'gap' });
  const run = h('button', { className: 'outline' }, 'Simulate');
  run.addEventListener('click', () => act(run, output, async () => {
    show(output, empty('Checking the claims ...', 'pulse'));
    const rule = current;
    const result = await post('/api/rules/simulate', { rule, file: file.value });
    if (rule === current) {
      impact = result;
      showImpact(output);
    }
  }));
  show(body, h('div', { className: 'panel' },
    h('div', { className: 'bar-row' }, field('Claim file', file, 'w240'), run, h('span', { className: 'push' }), back(2),
      h('button', { className: 'primary', onclick: () => goTo(4) }, 'Publish', icon('right'))),
    output));
  if (impact) {
    showImpact(output);
  } else {
    run.click();
  }
}

function showImpact(output) {
  const share = (part, whole, word) => (whole ? `${(100 * part / whole).toFixed(2)}% of ${count(whole)} ${word}` : `no ${word} in this file`);
  const card = (name, value, more) => h('div', { className: 'number-card' }, name, h('strong', {}, value), more);
  show(output,
    h('div', { className: 'grid3' },
      card('Lines hit', count(impact.lines_hit), share(impact.lines_hit, impact.lines, 'lines')),
      card('Claims hit', count(impact.claims_hit), share(impact.claims_hit, impact.claims, 'claims')),
      card('Paid for the lines hit', money(impact.paid), `on the lines ${current.id} would ${current.action.toLowerCase()}`)),
    impact.examples.length ? [h('h3', { className: 'gap' }, 'Examples'),
      table(['Example claim', 'Line', 'Code', right('Units'), right('Paid')], impact.examples.slice(0, SHOWN_EXAMPLES).map((line) => [
        h('span', { className: 'mono' }, line.claim_id), String(line.line_no), h('span', { className: 'mono' }, line.hcpcs), right(line.units), right(money(line.paid))]), 'dense')]
      : h('p', { className: 'hint gap' }, 'No line in this file meets the conditions.'));
}

// --- 4. Publish

function publish() {
  const message = h('div', { className: 'message gap' });
  const save = h('button', {}, 'Save draft');
  const saveAndPublish = h('button', { className: 'primary' }, 'Save and publish');
  const store = (button, alsoPublish) => button.addEventListener('click', () => act(button, message, async () => {
    const version = await post('/api/rules', { rule: current, text: request });
    if (alsoPublish) {
      await post('/api/rules/publish', { id: version.rule.id, version: version.version });
    }
    saved = { version: version.version, active: alsoPublish };
    await Promise.all([loadRules(), refresh()]);
    publish();
  }));
  store(save, false);
  store(saveAndPublish, true);
  const name = saved ? `${current.id} v${saved.version}` : '';
  show(body,
    h('div', { className: 'panel w460' },
      h('div', { className: 'row' }, h('span', { className: 'rule-id' }, current.id),
        saved?.active ? pill('good', `v${saved.version} active`, 'check') : pill('', saved ? `v${saved.version} draft` : 'draft')),
      facts(current, false),
      h('div', { className: 'row gap' },
        (findings ?? []).map((finding) => pill(FINDINGS[finding.kind][0], FINDINGS[finding.kind][1] + (finding.other_id ? ` with ${finding.other_id}` : ''), FINDINGS[finding.kind][2])),
        findings?.length === 0 ? pill(...NO_PROBLEMS) : null,
        impact ? pill('', `${plural(impact.lines_hit, 'line')} hit`) : null)),
    h('div', { className: 'panel' }, h('h2', { className: 'large' }, 'Save it'),
      h('p', { className: 'gap-small' }, 'Every save adds a version. A published rule runs from the next claim on, also in a running stream.'),
      h('div', { className: 'row gap' }, back(3), save, saveAndPublish), message,
      saved ? h('div', { className: 'saved', role: 'status' }, icon('ok'), h('p', {}, h('strong', {}, saved.active ? `${name} is active.` : `${name} is saved as a draft.`),
        saved.active ? 'It checks claims from the next one on. ' : 'It does not check claims yet. ', h('a', { href: '#rules/saved' }, 'See saved rules'))) : null));
}

// --- Saved rules

async function loadRules() {
  try {
    history = await get('/api/rules');
    showSaved();
  } catch (error) {
    show(savedList, problems(error));
  }
}

function showSaved() {
  if (history.length === 0) {
    show(savedList, empty('There are no rules yet.', 'pen'));
    return;
  }
  const button = (label, action) => {
    const element = h('button', { className: 'low' }, label);
    element.addEventListener('click', () => act(element, savedMessage, async () => {
      show(savedMessage);
      await action();
    }));
    return element;
  };
  const change = (path, content) => async () => {
    await post(path, content);
    await Promise.all([loadRules(), refresh()]);
  };
  show(savedList, table(['Rule', 'Version', 'State', 'Action', 'Message', ''], [...history].reverse().flatMap(({ id, versions }) => [...versions].reverse().map((version) => [
    h('code', {}, id), `v${version.version}`, pill(...STATUS[version.status]), pill(...ACTIONS[version.rule.action]), version.rule.message,
    h('div', { className: 'row' },
      button('Edit', async () => {
        setRule(version.rule, version.text, null);
        text.value = version.text ?? '';
        location.hash = 'rules';
        goTo(2);
      }),
      version.status === 'ACTIVE' ? button('Retire', change('/api/rules/retire', { id }))
        : button('Publish', change('/api/rules/publish', { id, version: version.version })))])), 'versions'));
}
