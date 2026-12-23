// Release analyzer: what a new quarter changes in the tables, on claims, and at the edges of each rule.
import { act, claimType, claimTypeSelect, codePill, count, empty, field, fill, get, h, icon, money, pill, post, problems, right, show, table, tabs, track } from './common.js';

const TABS = { '#release': 'Summary', '#release/effect': 'Effect on claims', '#release/changed': 'Changed rules' };
/** Kind: [name in the filter, name in the summary, color of the bar] */
const PTP_KINDS = {
  PTP_ADDED: ['PTP pairs added', 'Pairs added', ''], PTP_DELETED: ['PTP pairs deleted', 'Pairs deleted', 'bad'],
  PTP_INDICATOR: ['PTP modifier indicator changed', 'Modifier indicator changed', 'bypass'],
};
const MUE_KINDS = {
  MUE_ADDED: ['MUE codes added', 'Codes added', ''], MUE_DELETED: ['MUE codes deleted', 'Codes deleted', 'bad'], MUE_VALUE: ['MUE value changed', 'Value changed', 'bypass'],
  MUE_MAI: ['MUE MAI changed', 'MAI changed', 'bypass'], MUE_VALUE_AND_MAI: ['MUE value and MAI changed', 'Value and MAI changed', 'bypass'],
};
const OUTCOMES = {
  NEWLY_FLAGGED: ['bad', 'Newly flagged', 'alert'], NO_LONGER_FLAGGED: ['good', 'No longer flagged', 'ok'], OTHER_EDITS: ['', 'Flagged by other rules', 'minus'],
};
const PASS = ['good', 'Pass', 'check'];
const SHOWN_RULES = 4;
const SHOWN_EXAMPLES = 3;

const from = h('select', { className: 'mono quarter-choice' });
const to = h('select', { className: 'mono quarter-choice' });
const type = claimTypeSelect();
const compare = h('button', { className: 'primary' }, 'Compare');
const message = h('div', { className: 'message' });
const tabBar = h('div');
const summary = h('div', { className: 'column fill' });
const kind = h('select', {}, h('option', { value: '' }, 'All changes'), Object.entries({ ...PTP_KINDS, ...MUE_KINDS }).map(([value, [name]]) => h('option', { value }, name)));
const code = h('input', { className: 'mono', placeholder: 'Any code' });
const changes = h('div', { className: 'scroll', tabIndex: 0, 'aria-label': 'Changed rules' });
const more = h('p', { className: 'small gap-small' });
const cases = h('div', { className: 'panel', 'aria-live': 'polite' });
const file = h('select', { className: 'mono' });
const replay = h('button', { className: 'outline' }, 'Check claims with both quarters');
const replayed = h('div', { 'aria-live': 'polite' });
const parts = {
  '#release': summary,
  '#release/effect': h('div', { className: 'panel fill' },
    h('div', { className: 'bar-row' }, field('Claim file', file, 'w214'), replay,
      h('p', { className: 'hint beside' }, 'Every claim is checked twice, as if it had happened in the older and in the newer quarter.')), replayed),
  '#release/changed': h('div', { className: 'split fill changed' },
    h('div', { className: 'panel w540' }, h('div', { className: 'filters' }, field('Kind', kind), field('Code', code)), changes, more), cases),
};

let shown = null; // the comparison on the page: {from, to, claim_type}
let ready = false;
let opened = false;

export function build(section) {
  show(section, h('section', { className: 'panel compare', 'aria-label': 'Compare' }, field('From', from), icon('right'), field('To', to), field('Claim type', type), compare),
    message, tabBar, Object.values(parts));
  compare.addEventListener('click', () => act(compare, message, async () => {
    show(message, h('p', { className: 'hint' }, 'Comparing the tables ...'));
    const chosen = { from: from.value, to: to.value, claim_type: type.value };
    const release = await get('/api/release', chosen);
    shown = chosen;
    kind.value = '';
    code.value = '';
    show(message);
    showReplayHint();
    showSummary(release);
    showChanges(release);
    replay.disabled = false;
  }));
  const filter = async () => {
    if (!shown) {
      return;
    }
    try {
      showChanges(await get('/api/release', { ...shown, kind: kind.value, code: code.value }));
    } catch (error) {
      show(changes, problems(error));
    }
  };
  kind.addEventListener('change', filter);
  code.addEventListener('change', filter);
  replay.disabled = true;
  replay.addEventListener('click', () => act(replay, replayed, async () => {
    show(replayed, h('div', { className: 'gap' }, empty('Checking the claims ...', 'pulse')));
    const chosen = shown;
    const result = await post('/api/release/replay', { ...chosen, file: file.value });
    if (chosen === shown) {
      showReplay(result);
    }
  }));
}

export function open([part]) {
  const current = `#release${part ? `/${part}` : ''}`;
  show(tabBar, tabs('Release analyzer', TABS, current));
  for (const [address, element] of Object.entries(parts)) {
    element.hidden = address !== current;
  }
  opened = true;
  compareFirst();
}

export function update(status) {
  fill(from, status.quarters.slice(0, -1), status.quarters.at(-2));
  fill(to, status.quarters.slice(1), status.quarters.at(-1));
  fill(file, status.files, status.files.at(-1));
  ready = status.quarters.length > 1;
  compareFirst();
}

/** Compares the newest two quarters when somebody first looks at this view. */
function compareFirst() {
  if (ready && opened && !shown && !compare.disabled && !message.hasChildNodes()) {
    compare.click();
  }
}

// --- Summary

function showSummary(release) {
  const most = Math.max(...Object.keys({ ...PTP_KINDS, ...MUE_KINDS }).map((key) => release.counts[key]), 1);
  const panel = (title, kinds) => h('div', { className: 'panel' }, h('h2', {}, title), h('div', { className: 'gap-small' },
    Object.entries(kinds).map(([key, [, name, style]]) => h('div', { className: 'kind' }, h('span', {}, name), track(release.counts[key], most, style), h('strong', {}, count(release.counts[key]))))));
  const swapped = release.counts.PTP_SWAPPED;
  show(summary,
    h('div', { className: 'headline' },
      h('p', {}, h('strong', {}, count(release.matching)), `${release.matching === 1 ? 'rule changes' : 'rules change'} between ${release.from} and ${release.to}`),
      h('div', { className: 'legend' }, h('span', {}, h('i'), 'added'), h('span', {}, h('i', { className: 'bad' }), 'deleted'), h('span', {}, h('i', { className: 'bypass' }), 'changed'))),
    h('div', { className: 'split kinds gap' }, panel('Code pairs (PTP)', PTP_KINDS), panel('Unit limits (MUE)', MUE_KINDS)),
    cmsLists(release),
    swapped ? h('p', { className: 'hint gap' }, `${count(swapped)} of the added pairs are a deleted pair with its columns swapped, so the other line is flagged now.`) : null);
}

/** How our changes compare with the lists that CMS published. Made-up tables have none. */
function cmsLists({ cms_lists: lists, to: quarter }) {
  if (lists.length === 0) {
    return null;
  }
  const different = lists.filter((list) => list.only_ours || list.only_cms);
  return h('p', { className: 'row gap' }, different.length ? pill('bad', 'Differs from CMS', 'alert') : pill('good', 'Matches CMS', 'check'),
    different.length ? different.map((list) => `${list.list}: ${list.only_ours} only ours, ${list.only_cms} only CMS`).join('. ')
      : `All ${lists.length} change lists that CMS published for ${quarter} have the same ${count(lists.reduce((sum, list) => sum + list.cms, 0))} entries.`);
}

// --- Effect on claims

function showReplayHint() {
  show(replayed, h('div', { className: 'gap' }, empty('Check the claims to see which ones get another result.', 'compare')));
}

function showReplay(result) {
  const ruleList = (rules) => (rules.length ? h('span', { className: 'row' }, rules.map((rule) => codePill('bad', rule))) : pill(...PASS));
  show(replayed,
    h('p', { className: 'sentence' }, `${count(result.claims_changed)} of ${count(result.claims)} claims ${result.claims_changed === 1 ? 'changes' : 'change'}.`),
    h('div', { className: 'outcomes' }, Object.entries(OUTCOMES).map(([key, [style, name, iconName]]) => h('div', { className: style }, h('h3', {}, icon(iconName), name),
      h('div', {}, h('strong', {}, count(result.lines_changed[key].lines)), result.lines_changed[key].lines === 1 ? 'line' : 'lines'), `${money(result.lines_changed[key].paid)} paid`))),
    result.rules.length ? h('div', { className: 'replay-tables' },
      table(['Rules that change the most lines', right('Starts on'), right('Stops on')], result.rules.slice(0, SHOWN_RULES).map((rule) => [
        h('code', {}, rule.rule_id), right(rule.started), right(rule.stopped)]), 'dense'),
      table(['Example', 'Code', 'Before', 'After'], differentExamples(result.examples).map((example) => [
        `${example.claim_id} line ${example.line_no}`, h('span', { className: 'mono' }, example.hcpcs), ruleList(example.before), ruleList(example.after)]))) : null);
}

/** The first example of each kind, then others, because the first ones are often all alike. */
function differentExamples(examples) {
  const first = examples.filter((example, i) => examples.findIndex((other) => other.kind === example.kind) === i);
  return [...first, ...examples.filter((example) => !first.includes(example))].slice(0, SHOWN_EXAMPLES);
}

// --- Changed rules

function describe(rule) {
  if (rule === null) {
    return 'none';
  }
  return 'indicator' in rule ? `indicator ${rule.indicator}` : `${rule.value} ${rule.value === 1 ? 'unit' : 'units'}, MAI ${rule.mai}`;
}

function showChanges(release) {
  more.textContent = release.matching > release.changes.length
    ? `The first ${release.changes.length} of ${count(release.matching)}. Filter by code to find others.` : '';
  if (release.changes.length === 0) {
    show(changes, h('p', { className: 'hint' }, 'No changed rule matches.'));
    show(cases, empty('Choose a rule on the left.', 'compare'));
    return;
  }
  const rows = release.changes.map((change) => {
    const row = h('tr', {}, h('th', { scope: 'row' }, h('button', { className: 'link mono', onclick: () => showCases(change, row) }, change.rule_id)),
      h('td', {}, describe(change.before)), h('td', {}, describe(change.after)));
    return row;
  });
  show(changes, table(['Rule', release.from, release.to], rows));
  showCases(release.changes[0], rows[0]);
}

async function showCases(change, row) {
  row.parentElement.querySelector('.chosen')?.classList.remove('chosen');
  row.classList.add('chosen');
  try {
    const list = await get('/api/release/cases', { ...shown, rule_id: change.rule_id });
    if (!row.classList.contains('chosen') || !row.isConnected) {
      return; // another rule was chosen meanwhile
    }
    const outcome = (lines) => {
      const fired = lines.filter((line) => line.edits.some((edit) => edit.rule_id === change.rule_id)).map((line) => line.line_no);
      const bypassed = lines.some((line) => line.trace.some((entry) => entry.rule_id === change.rule_id && entry.outcome === 'BYPASSED'));
      return fired.length ? pill('bad', `Fires on line ${fired.join(', ')}`, 'alert') : bypassed ? pill('bypass', 'Bypassed', 'pulse') : pill('', 'Does not fire', 'minus');
    };
    show(cases, h('p', { className: 'small' }, `Chosen rule, ${claimType(shown.claim_type).toLowerCase()}`), h('h2', { className: 'rule-id' }, change.rule_id),
      h('p', {}, `${describe(change.before)} in ${shown.from}, ${describe(change.after)} in ${shown.to}`),
      table(['Test claim', shown.from, shown.to], list.map((c) => [c.name, outcome(c.before), outcome(c.after)])),
      h('p', { className: 'source-note hint' }, icon('info'), 'This shows only what the chosen rule does. Other rules can fire on the same claim.'));
  } catch (error) {
    show(cases, problems(error));
  }
}
