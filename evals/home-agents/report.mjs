#!/usr/bin/env node
// A Markdown summary of results.jsonl: how often each mode did each task.
import fs from 'node:fs/promises';
import path from 'node:path';
import { MODES } from './modes.mjs';
import { TASKS } from './tasks.mjs';

const file = process.argv[2] ?? path.resolve(import.meta.dirname, '../../build/home-agents/results.jsonl');
const rows = (await fs.readFile(file, 'utf8')).split('\n').filter(Boolean).map((line) => JSON.parse(line));
const columns = [...new Map(rows.map((row) => [`${row.mode} ${row.model}`, { mode: row.mode, model: row.model }])).values()];
const of = (column) => rows.filter((row) => row.mode === column.mode && row.model === column.model);
const table = (head, body) => [head, head.map(() => '---'), ...body].map((line) => `| ${line.join(' | ')} |`).join('\n');
const share = (some, all) => `${Math.round((100 * some.length) / all.length)}%`;
const median = (values) => values.sort((a, b) => a - b)[Math.floor(values.length / 2)];

const summary = columns.map((column) => {
  const all = of(column);
  const costs = all.filter((row) => row.cost != null);
  return [MODES[column.mode]?.title ?? column.mode, column.model ?? 'none', all.length,
    ...['done', 'declined', 'wrong', 'failed'].map((outcome) => share(all.filter((row) => row.outcome === outcome), all)),
    `${median(all.map((row) => row.seconds))} s`,
    costs.length ? `$${(costs.reduce((sum, row) => sum + row.cost, 0) / costs.length).toFixed(3)}` : 'free'];
});
console.log(table(['Agent', 'Model', 'Trials', 'Done', 'Declined', 'Wrong', 'Failed', 'Median time', 'Cost a request'], summary));

const asked = TASKS.filter((task) => rows.some((row) => row.task === task.id));
const byTask = asked.map((task) => [task.say.join(' → '), ...columns.map((column) => {
  const all = of(column).filter((row) => row.task === task.id);
  if (!all.length) return '';
  const rest = [...new Set(all.map((row) => row.outcome).filter((outcome) => outcome !== 'done'))];
  const done = all.length - all.filter((row) => row.outcome !== 'done').length;
  return `${done}/${all.length}${rest.length ? ` ${rest.join(', ')}` : ''}`;
})]);
const names = columns.map(({ mode, model }) => `${mode}${model ? ` (${model.replace('claude-', '')})` : ''}`);
console.log(`\nTimes done, of times asked:\n\n${table(['Request', ...names], byTask)}`);
