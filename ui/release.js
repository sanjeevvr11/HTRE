// Release analyzer: what a new quarter changes in the tables, at the edges of each rule, and on real claims.
import { act, count, fill, get, h, money, number, post, problems, resultBadge, show, table } from './common.js';

const KINDS = {
  PTP_ADDED: 'PTP pairs added', PTP_DELETED: 'PTP pairs deleted', PTP_INDICATOR: 'PTP modifier indicator changed', MUE_ADDED: 'MUE codes added',
  MUE_DELETED: 'MUE codes deleted', MUE_VALUE: 'MUE value changed', MUE_MAI: 'MUE MAI changed', MUE_VALUE_AND_MAI: 'MUE value and MAI changed',
};
const OUTCOMES = { NEWLY_FLAGGED: 'Newly flagged', NO_LONGER_FLAGGED: 'No longer flagged', OTHER_EDITS: 'Flagged by other rules' };

const from = h('select');
const to = h('select');
const type = h('select', {}, h('option', { value: 'PRA' }, 'Practitioner (PRA)'), h('option', { value: 'OPH' }, 'Outpatient hospital (OPH)'));
const compare = h('button', { className: 'primary' }, 'Compare');
const message = h('div', { className: 'gap' });
const summary = h('div');
const kind = h('select', {}, h('option', { value: '' }, 'All changes'), Object.entries(KINDS).map(([value, name]) => h('option', { value }, name)));
const code = h('input', { size: 10, placeholder: 'Any code' });
const changes = h('div', { className: 'gap' });
const cases = h('div');
const file = h('select');
const replay = h('button', { className: 'primary' }, 'Check claims with both quarters');
const replayed = h('div', { className: 'gap' });
const results = h('div', { hidden: true },
  h('div', { className: 'panel' }, h('h2', {}, 'Effect on claims'),
    h('p', { className: 'hint' }, 'Every claim is checked twice, as if it had happened in the older and in the newer quarter.'),
    h('div', { className: 'row' }, h('label', {}, 'Claim file', file), replay), replayed),
  h('div', { className: 'columns' },
    h('div', { className: 'panel' }, h('h2', {}, 'Changed rules'),
      h('div', { className: 'row' }, h('label', {}, 'Kind', kind), h('label', {}, 'Code', code)), changes),
    h('div', { className: 'panel' }, h('h2', {}, 'Claims at the edge of a rule'), cases)));

let shown = null; // the comparison on the page: {from, to, claim_type}

export function build(section) {
  show(section,
    h('div', { className: 'panel' },
      h('div', { className: 'row' }, h('label', {}, 'From', from), h('label', {}, 'To', to), h('label', {}, 'Claim type', type), compare),
      message, summary),
    results);
  compare.addEventListener('click', () => act(compare, message, async () => {
    show(message, h('p', { className: 'hint' }, 'Comparing the tables ...'));
    const chosen = { from: from.value, to: to.value, claim_type: type.value };
    const release = await get('/api/release', chosen);
    shown = chosen;
    kind.value = '';
    code.value = '';
    show(message);
    show(replayed);
    showSummary(release);
    showChanges(release);
    results.hidden = false;
  }));
  const filter = async () => {
    try {
      showChanges(await get('/api/release', { ...shown, kind: kind.value, code: code.value }));
    } catch (error) {
      show(changes, problems(error));
    }
  };
  kind.addEventListener('change', filter);
  code.addEventListener('change', filter);
  replay.addEventListener('click', () => act(replay, replayed, async () => {
    show(replayed, h('p', { className: 'hint' }, 'Checking the claims ...'));
    showReplay(await post('/api/release/replay', { ...shown, file: file.value }));
  }));
}

export function update(status) {
  fill(from, status.quarters.slice(0, -1), status.quarters.at(-2));
  fill(to, status.quarters.slice(1), status.quarters.at(-1));
  fill(file, status.files, status.files.at(-1));
}

function showSummary(release) {
  const lists = release.cms_lists;
  const same = lists.every((list) => list.only_ours === 0 && list.only_cms === 0);
  show(summary, h('h3', {}, `${release.claim_type}, ${release.from} to ${release.to}`),
    table(['Change', number('Rules')], Object.entries(KINDS).map(([key, name]) => [name, number(release.counts[key])])),
    release.counts.PTP_SWAPPED ? h('p', { className: 'gap hint' }, `${count(release.counts.PTP_SWAPPED)} of the added pairs are a deleted pair with its columns swapped, so the other line is flagged now.`) : null,
    lists.length ? h('p', { className: 'gap' }, h('span', { className: `badge ${same ? 'good' : 'bad'}` }, same ? 'Matches CMS' : 'Differs from CMS'),
      same ? ` All ${lists.length} change lists that CMS published for ${release.to} have the same ${count(lists.reduce((sum, list) => sum + list.cms, 0))} entries.`
        : ` ${lists.filter((list) => list.only_ours || list.only_cms).map((list) => `${list.list}: ${list.only_ours} only ours, ${list.only_cms} only CMS`).join('. ')}.`) : null);
}

function describe(rule) {
  if (rule === null) {
    return 'none';
  }
  return 'indicator' in rule ? `indicator ${rule.indicator}` : `${rule.value} units, MAI ${rule.mai}`;
}

function showChanges(release) {
  show(cases, h('p', { className: 'hint' }, 'Choose a rule on the left.'));
  if (release.changes.length === 0) {
    show(changes, h('p', { className: 'hint' }, 'No changed rule matches.'));
    return;
  }
  const rows = release.changes.map((change) => {
    const row = h('tr', {}, h('td', {}, h('button', { className: 'link code', onclick: () => showCases(change, row) }, change.rule_id)),
      h('td', {}, describe(change.before)), h('td', {}, describe(change.after)));
    return row;
  });
  show(changes, table(['Rule', release.from, release.to], rows),
    release.matching > rows.length ? h('p', { className: 'gap hint' }, `The first ${rows.length} of ${count(release.matching)}. Filter by code to find others.`) : null);
}

async function showCases(change, row) {
  row.parentElement.querySelector('.chosen')?.classList.remove('chosen');
  row.classList.add('chosen');
  try {
    const list = await get('/api/release/cases', { ...shown, rule_id: change.rule_id });
    const outcome = (lines) => {
      const fired = lines.filter((line) => line.edits.some((edit) => edit.rule_id === change.rule_id)).map((line) => line.line_no);
      const bypassed = lines.some((line) => line.trace.some((entry) => entry.rule_id === change.rule_id && entry.outcome === 'BYPASSED'));
      return fired.length ? h('span', { className: 'badge bad' }, `Fires on line ${fired.join(', ')}`)
        : bypassed ? h('span', { className: 'badge quiet' }, 'Bypassed') : resultless();
    };
    show(cases, h('p', {}, h('code', {}, change.rule_id), `: ${describe(change.before)} in ${shown.from}, ${describe(change.after)} in ${shown.to}`),
      table(['Claim', shown.from, shown.to], list.map((c) => [c.name, outcome(c.before), outcome(c.after)])),
      h('p', { className: 'gap hint' }, 'This shows only what the chosen rule does. Other rules can fire on the same claim.'));
  } catch (error) {
    show(cases, problems(error));
  }
}

const resultless = () => h('span', { className: 'badge good' }, 'Does not fire');

function showReplay(result) {
  show(replayed,
    h('p', {}, `${count(result.claims_changed)} of ${count(result.claims)} claims change.`),
    table(['Lines', number('Count'), number('Paid')], Object.entries(OUTCOMES).map(([key, name]) => [
      name, number(result.lines_changed[key].lines), number(money(result.lines_changed[key].paid))])),
    result.rules.length ? h('div', { className: 'columns' },
      h('div', {}, h('h3', {}, 'Rules that change the most lines'),
        table(['Rule', number('Starts on'), number('Stops on')], result.rules.slice(0, 10).map((rule) => [
          h('code', {}, rule.rule_id), number(rule.started), number(rule.stopped)]))),
      h('div', {}, h('h3', {}, 'Examples'),
        table(['Claim', 'Code', 'Before', 'After'], result.examples.map((example) => [
          `${example.claim_id} line ${example.line_no}`, h('code', {}, example.hcpcs), ruleList(example.before), ruleList(example.after)])))) : null);
}

function ruleList(rules) {
  return rules.length ? h('ul', { className: 'plain' }, rules.map((rule) => h('li', {}, h('code', {}, rule)))) : resultBadge('PASS');
}
