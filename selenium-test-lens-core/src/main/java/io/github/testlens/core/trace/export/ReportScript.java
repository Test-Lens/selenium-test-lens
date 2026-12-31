package io.github.testlens.core.trace.export;

/**
 * Inline progressive-enhancement script. Every section is readable without it: filters, toggles, sorting and the
 * copy button only appear once the script has marked the document as enhanced. No network request is made.
 */
final class ReportScript {
    private ReportScript() {}

    static String script() {
        return "<script>" + REPORT + LEGACY + "</script>";
    }

    private static final String REPORT = """
            (() => {
              const root = document.documentElement;
              root.classList.add('report-enhanced');

              document.querySelectorAll('time[data-local-time]').forEach(element => {
                const value = new Date(element.getAttribute('datetime'));
                if (Number.isNaN(value.getTime())) return;
                element.title = element.textContent;
                element.textContent = value.toLocaleString(root.lang || undefined, {day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit'});
              });

              document.querySelectorAll('[data-copy-target]').forEach(button => {
                const source = document.getElementById(button.getAttribute('data-copy-target'));
                const status = document.getElementById(button.getAttribute('data-copy-status'));
                if (!source) return;
                const label = button.textContent;
                const done = text => {
                  button.textContent = text;
                  if (status) status.textContent = text;
                  setTimeout(() => { button.textContent = label; }, 2000);
                };
                const fallback = text => {
                  const area = document.createElement('textarea');
                  area.value = text;
                  area.setAttribute('readonly', '');
                  area.style.position = 'fixed';
                  area.style.opacity = '0';
                  document.body.append(area);
                  area.select();
                  let copied = false;
                  try { copied = document.execCommand('copy'); } catch (ignored) { copied = false; }
                  area.remove();
                  done(copied ? 'Copied' : 'Copy failed');
                };
                button.addEventListener('click', () => {
                  const text = source.textContent;
                  if (navigator.clipboard && window.isSecureContext) {
                    navigator.clipboard.writeText(text).then(() => done('Copied'), () => fallback(text));
                  } else {
                    fallback(text);
                  }
                });
              });

              document.querySelectorAll('[data-shot-group]').forEach(control => {
                const group = control.getAttribute('data-shot-group');
                const shots = Array.from(document.querySelectorAll(`.tl-shot[data-shot-group="${group}"]`));
                const names = Array.from(document.querySelectorAll(`[data-shot-name][data-shot-group="${group}"]`));
                const select = variant => {
                  control.querySelectorAll('button[data-variant]').forEach(button =>
                    button.setAttribute('aria-pressed', String(button.getAttribute('data-variant') === variant)));
                  shots.forEach(shot => { shot.hidden = shot.getAttribute('data-variant') !== variant; });
                  names.forEach(name => name.classList.toggle('is-current', name.getAttribute('data-variant') === variant));
                };
                control.querySelectorAll('button[data-variant]').forEach(button =>
                  button.addEventListener('click', () => select(button.getAttribute('data-variant'))));
                select(control.querySelector('button[aria-pressed="true"]')?.getAttribute('data-variant') || 'hud');
              });

              // Test flow: native <details> disclosure, with filters layered on top. Nothing here hides content
              // from a reader without JavaScript; every node is in the document and can be opened by keyboard.
              const flowResets = [];
              document.querySelectorAll('[data-flow]').forEach(flow => {
                const nodes = Array.from(flow.querySelectorAll('.tl-node'));
                const none = flow.querySelector('.tl-flow-none');
                const search = flow.querySelector('[data-flow-search]');
                const failuresChip = flow.querySelector('[data-flow-toggle="failures"]');
                const disclosure = node => node.querySelector(':scope > details');
                const disclosures = () => Array.from(flow.querySelectorAll('.tl-node > details, details.tl-diag, details.tl-unassigned'));
                const retriesChip = flow.querySelector('[data-flow-toggle="retries"]');
                let failuresOnly = false;
                let retriesOnly = false;
                let query = '';
                let beforeSearch = null;
                const apply = () => {
                  const active = failuresOnly || retriesOnly || query !== '';
                  const keep = new Set();
                  if (active) {
                    nodes.forEach(node => {
                      if (failuresOnly && node.dataset.failed !== 'true') return;
                      if (retriesOnly && node.dataset.retried !== 'true') return;
                      if (query !== '' && !(node.dataset.search ?? node.querySelector('.tl-node-name').textContent.toLowerCase()).includes(query)) return;
                      for (let parent = node; parent && parent !== flow; parent = parent.parentElement) {
                        if (parent.classList.contains('tl-node')) keep.add(parent);
                      }
                      if (query !== '') {
                        node.querySelectorAll('.tl-node').forEach(child => {
                          if (!failuresOnly || child.dataset.failed === 'true') keep.add(child);
                        });
                      }
                    });
                  }
                  nodes.forEach(node => node.classList.toggle('is-filtered', active && !keep.has(node)));
                  if (query !== '') {
                    nodes.forEach(node => {
                      const details = disclosure(node);
                      if (details && keep.has(node) && node.querySelector('.tl-node:not(.is-filtered)')) details.open = true;
                    });
                  }
                  if (none) none.hidden = !(active && keep.size === 0);
                };
                flow.querySelectorAll('[data-flow-action]').forEach(button => button.addEventListener('click', () => {
                  const open = button.dataset.flowAction === 'expand';
                  disclosures().forEach(details => { details.open = open; });
                }));
                flow.querySelectorAll('[data-flow-toggle]').forEach(button => button.addEventListener('click', () => {
                  const pressed = button.getAttribute('aria-pressed') !== 'true';
                  button.setAttribute('aria-pressed', String(pressed));
                  const kind = button.dataset.flowToggle;
                  if (kind === 'failures') { failuresOnly = pressed; apply(); }
                  if (kind === 'retries') { retriesOnly = pressed; apply(); }
                  if (kind === 'diagnostics') flow.classList.toggle('hide-diagnostics', !pressed);
                  if (kind === 'network') flow.classList.toggle('hide-network', !pressed);
                }));
                if (search) {
                  search.addEventListener('input', () => {
                    const next = search.value.trim().toLowerCase();
                    if (next !== '' && beforeSearch === null) {
                      beforeSearch = new Map(nodes.map(node => [node, disclosure(node)?.open === true]));
                    }
                    query = next;
                    if (next === '' && beforeSearch !== null) {
                      beforeSearch.forEach((open, node) => { const details = disclosure(node); if (details) details.open = open; });
                      beforeSearch = null;
                    }
                    apply();
                  });
                }
                flowResets.push(target => {
                  if (!flow.contains(target) || !target.closest('.is-filtered')) return;
                  failuresOnly = false;
                  retriesOnly = false;
                  query = '';
                  beforeSearch = null;
                  if (search) search.value = '';
                  if (failuresChip) failuresChip.setAttribute('aria-pressed', 'false');
                  if (retriesChip) retriesChip.setAttribute('aria-pressed', 'false');
                  apply();
                });
                flowResets.push(target => {
                  if (!flow.contains(target)) return;
                  const diagnostic = target.closest('[data-diag]');
                  if (!diagnostic) return;
                  ['diagnostics', 'network'].forEach(kind => {
                    if (kind === 'network' && diagnostic.dataset.diag !== 'network') return;
                    flow.classList.remove('hide-' + kind);
                    const chip = flow.querySelector(`[data-flow-toggle="${kind}"]`);
                    if (chip) chip.setAttribute('aria-pressed', 'true');
                  });
                });
              });

              // Session telemetry: an index over the requests stored in the flow.
              document.querySelectorAll('table.tl-telemetry-table').forEach(table => {
                const rows = Array.from(table.tBodies[0].rows);
                const chips = Array.from(document.querySelectorAll(`[data-telemetry="${table.id}"]`));
                const input = document.querySelector(`[data-telemetry-search="${table.id}"]`);
                let filter = 'all';
                let query = '';
                const apply = () => rows.forEach(row => {
                  row.hidden = (filter === 'failed' && row.dataset.failed !== 'true')
                    || (query !== '' && !(row.dataset.search || '').includes(query));
                });
                chips.forEach(chip => chip.addEventListener('click', () => {
                  filter = chip.dataset.telemetryFilter;
                  chips.forEach(other => other.setAttribute('aria-pressed', String(other === chip)));
                  apply();
                }));
                if (input) input.addEventListener('input', () => { query = input.value.trim().toLowerCase(); apply(); });
                flowResets.push(target => {
                  const row = target.closest('tr');
                  if (!row || !table.contains(row) || !row.hidden) return;
                  filter = 'all';
                  query = '';
                  if (input) input.value = '';
                  chips.forEach(chip => chip.setAttribute('aria-pressed', String(chip.dataset.telemetryFilter === 'all')));
                  apply();
                });
              });

              // WebDriver commands: the page has them once, as text. Lists and the table are built when they are opened.
              const commandSources = new Map();
              const commandSource = id => {
                if (commandSources.has(id)) return commandSources.get(id);
                const host = document.getElementById(id);
                const lines = name => (host?.querySelector(`[data-part="${name}"]`)?.textContent || '').split('\\n').filter(line => line !== '').map(line => line.split('\\t'));
                const scopes = new Map(lines('scopes').map(([key, kind, name, where, outside]) => [key, {key, kind, name, where, outside: outside === 'outside'}]));
                const callers = new Map(lines('callers'));
                const threads = new Map(lines('threads'));
                const rows = lines('rows').map(([number, start, length, name, target = '', detail = '', result = '', by = '', scope = '', api = '', caller = '', thread = '']) => {
                  const origin = by.split(':')[0];
                  const failed = result.startsWith('! ');
                  const within = scopes.get(scope);
                  const event = origin === 'Browser';
                  const tags = [{Test: 'test', Lens: 'lens-operation', Diagnostics: 'lens-diagnostic', Browser: 'event'}[origin]];
                  if (within?.kind === 'WAIT') tags.push('poll');
                  if (!event && (!within || within.outside)) tags.push('outside');
                  if (failed) tags.push('error');
                  return {number, start: Number(start), length: length === '' ? null : Number(length), name, target, detail, failed, event, tags, within, api,
                    result: failed ? result.slice(2) : result === '?' ? 'no answer recorded' : result, open: result === '?',
                    by: {Test: 'Test', Lens: 'Lens operation', Diagnostics: 'Lens diagnostics', Browser: 'Browser (BiDi)'}[origin] + by.slice(origin.length),
                    where: event ? 'Not attributed' : within ? within.where : 'Outside every step', caller: callers.get(caller) || '', thread: threads.get(thread) || ''};
                });
                const byNumber = new Map(rows.map(row => [row.number, row]));
                const source = {rows, byNumber, threads: threads.size};
                commandSources.set(id, source);
                return source;
              };
              const make = (tag, className, text) => {
                const element = document.createElement(tag);
                if (className) element.className = className;
                if (text) element.textContent = text;
                return element;
              };
              const spent = value => value === null ? '\u2014' : value < 10 ? value.toFixed(1) + ' ms' : value < 1000 ? Math.floor(value) + ' ms'
                : value < 60000 ? (value / 1000).toFixed(1) + ' s' : Math.floor(value / 60000) + ' min ' + String(Math.floor(value % 60000 / 1000)).padStart(2, '0') + ' s';
              const startedAt = value => '+' + (value < 1000 ? Math.max(0, Math.floor(value)) + ' ms' : spent(value));
              const commandText = (parent, row) => {
                parent.append(make('code', '', row.name));
                if (row.target) parent.append(' ', make('code', 'tl-command-target', row.target));
                if (row.detail) parent.append(' ', make('span', 'tl-net-note', row.detail));
              };
              const commandResult = (parent, row) => {
                if (!row.result) return;
                // A lookup that found nothing is how a wait polls; only other errors stand out.
                const kind = row.failed ? (row.name.startsWith('findE') || row.name.startsWith('findC') ? 'started' : 'failed') : row.open ? 'started' : '';
                parent.append(kind ? make('span', 'tl-status ' + kind, row.result) : make('span', 'tl-net-note', row.result));
              };
              const PAGE = 1000;
              const more = (text, label, action) => {
                const line = make('div', 'tl-command-more', '');
                const button = make('button', '', label);
                button.type = 'button';
                button.addEventListener('click', action);
                line.append(make('span', '', text), button);
                return line;
              };
              const buildList = list => {
                if (list.dataset.built) return;
                list.dataset.built = 'true';
                const key = 's' + list.dataset.commandScope;
                const rows = commandSource(list.dataset.commandSource).rows.filter(row => row.within?.key === key);
                const prefix = list.dataset.commandSource.replace(/tl-command-data$/, '');
                list.textContent = '';
                let shown = 0;
                const next = () => {
                  list.querySelector('.tl-command-more')?.parentElement.remove();
                  rows.slice(shown, shown + PAGE).forEach(row => {
                    const item = make('li', 'tl-net', '');
                    item.dataset.failed = String(row.failed);
                    item.append(make('span', 'tl-net-time', startedAt(row.start)));
                    commandText(item, row);
                    item.append(make('span', 'tl-net-note', spent(row.length)));
                    commandResult(item, row);
                    if (row.tags[0] === 'lens-diagnostic') item.append(make('span', 'tl-net-note', row.by));
                    const link = make('a', 'tl-ref', 'on the time axis');
                    link.href = '#' + prefix + 'tl-cmd-' + row.number;
                    item.append(link);
                    list.append(item);
                  });
                  shown += PAGE;
                  if (shown < rows.length) {
                    const item = make('li', '', '');
                    item.append(more(`${rows.length - shown} more commands`, 'Show more', next));
                    list.append(item);
                  }
                };
                next();
              };
              const buildFacts = host => {
                if (host.dataset.built) return;
                host.dataset.built = 'true';
                const row = commandSource(host.dataset.commandSource).byNumber.get(host.dataset.commandNumber);
                if (!row) return;
                const facts = make('dl', 'tl-op-facts', '');
                const fact = (term, value, code) => {
                  if (!value) return;
                  const text = make('dd', '', code ? '' : value);
                  if (code) text.append(make('code', '', value));
                  facts.append(make('dt', '', term), text);
                };
                fact('API call', row.api, true);
                fact('Command', row.name, true);
                fact('Target', row.target, true);
                fact('Parameters', row.detail, false);
                fact('Error', row.failed ? row.result : '', true);
                fact('Started', startedAt(row.start), false);
                fact('Duration', spent(row.length), false);
                fact('Called from', row.caller, true);
                fact('Thread', row.thread, false);
                const link = make('a', 'tl-ref', 'on the time axis');
                link.href = '#' + host.dataset.commandSource.replace(/tl-command-data$/, '') + 'tl-cmd-' + row.number;
                host.append(facts, link);
              };
              const commandTables = [];
              document.querySelectorAll('[data-command-table]').forEach(host => {
                const id = host.dataset.commandTable;
                const prefix = host.dataset.commandPrefix;
                const chips = Array.from(document.querySelectorAll(`[data-commands="${id}"]`));
                const input = document.querySelector(`[data-command-search="${id}"]`);
                const openGroups = new Set();
                let filter = 'all';
                let query = '';
                let from = 0;
                let built = false;
                const matches = row => (filter === 'all' || row.tags.includes(filter))
                  && (query === '' || [row.name, row.target, row.detail, row.result, row.api, row.caller, row.where].join(' ').toLowerCase().includes(query));
                // Consecutive commands of one wait or operation are one line until a reader opens them.
                const items = () => {
                  const source = commandSource(host.dataset.commandSource);
                  if (filter !== 'all' || query !== '') return source.rows.filter(matches);
                  const result = [];
                  for (let index = 0; index < source.rows.length;) {
                    const first = source.rows[index];
                    let end = index + 1;
                    const grouped = first.within && (first.within.kind === 'WAIT' || first.within.kind === 'OPERATION');
                    while (grouped && end < source.rows.length && source.rows[end].within === first.within) end++;
                    if (end - index < 4) { result.push(...source.rows.slice(index, end)); index = end; continue; }
                    const rows = source.rows.slice(index, end);
                    result.push({group: first.number, rows, scope: first.within});
                    if (openGroups.has(first.number)) result.push(...rows);
                    index = end;
                  }
                  return result;
                };
                const line = (row, threads) => {
                  const element = make('tr', '', '');
                  element.id = prefix + 'tl-cmd-' + row.number;
                  element.dataset.failed = String(row.failed);
                  element.dataset.tags = row.tags.join(' ');
                  const cell = (className, text) => { const value = make('td', className, text); element.append(value); return value; };
                  cell('tl-time', startedAt(row.start));
                  commandText(cell('', ''), row);
                  commandResult(cell('', ''), row);
                  cell('tl-time', spent(row.length));
                  cell('', row.by);
                  cell('', row.where);
                  const code = cell('tl-command-code', '');
                  if (row.api) code.append(make('code', '', row.api));
                  if (row.caller) code.append(row.api ? ' ' : '', make('span', '', row.caller));
                  if (threads) cell('', row.event ? '' : row.thread);
                  return element;
                };
                const group = (item, columns) => {
                  const element = make('tr', 'tl-command-group', '');
                  element.append(make('td', 'tl-time', startedAt(item.rows[0].start)));
                  const cell = make('td', '', '');
                  cell.colSpan = columns - 1;
                  const last = item.rows[item.rows.length - 1];
                  const errors = item.rows.filter(row => row.failed).length;
                  const button = make('button', '', openGroups.has(item.group) ? 'Hide' : 'Show');
                  button.type = 'button';
                  button.setAttribute('aria-expanded', String(openGroups.has(item.group)));
                  button.addEventListener('click', () => {
                    if (!openGroups.delete(item.group)) openGroups.add(item.group);
                    render();
                    host.querySelector(`[data-group="${item.group}"] button`)?.focus();
                  });
                  element.dataset.group = item.group;
                  cell.append(make('code', '', item.scope.name), ` \u00b7 ${item.rows.length} commands${errors ? `, ${errors} without a match or with an error` : ''} \u00b7 `
                    + spent(last.start + (last.length || 0) - item.rows[0].start) + ' ', button);
                  element.append(cell);
                  return element;
                };
                const render = () => {
                  built = true;
                  const threads = commandSource(host.dataset.commandSource).threads > 1;
                  const all = items();
                  if (from >= all.length) from = 0;
                  const table = make('table', 'tl-table tl-command-table', '');
                  table.id = id;
                  table.append(make('caption', 'tl-sr', 'WebDriver commands and browser events in chronological order'));
                  const heads = ['Time', 'Command', 'Result', 'Duration', 'Sent by', 'Where', 'Called from'].concat(threads ? ['Thread'] : []);
                  const head = make('tr', '', '');
                  heads.forEach(text => { const cell = make('th', '', text); cell.scope = 'col'; head.append(cell); });
                  table.createTHead().append(head);
                  const body = table.createTBody();
                  all.slice(from, from + PAGE).forEach(item => body.append(item.group ? group(item, heads.length) : line(item, threads)));
                  const parts = [];
                  if (from > 0) parts.push(more(`${from} earlier lines`, 'Show earlier', () => { from = Math.max(0, from - PAGE); render(); }));
                  parts.push(table);
                  if (from + PAGE < all.length) parts.push(more(`${all.length - from - PAGE} later lines`, 'Show later', () => { from += PAGE; render(); }));
                  host.replaceChildren(...parts);
                };
                const select = value => {
                  filter = value;
                  chips.forEach(chip => chip.setAttribute('aria-pressed', String(chip.dataset.commandFilter === value)));
                };
                chips.forEach(chip => chip.addEventListener('click', () => { select(chip.dataset.commandFilter); from = 0; render(); }));
                if (input) input.addEventListener('input', () => { query = input.value.trim().toLowerCase(); from = 0; render(); });
                commandTables.push({host, prefix, build: () => { if (!built) render(); }, show: number => {
                  if (!commandSource(host.dataset.commandSource).byNumber.has(number)) return;
                  select('all');
                  query = '';
                  if (input) input.value = '';
                  const inside = items().find(item => item.group && item.rows.some(row => row.number === number));
                  if (inside) openGroups.add(inside.group);
                  from = Math.floor(items().findIndex(item => item.number === number) / PAGE) * PAGE;
                  render();
                  document.getElementById(prefix + 'tl-cmd-' + number)?.classList.add('is-target');
                }});
              });
              const buildCommands = details => {
                details.querySelectorAll('[data-command-scope]').forEach(list => { if (list.closest('details') === details) buildList(list); });
                details.querySelectorAll('[data-command-number]').forEach(facts => { if (facts.closest('details') === details) buildFacts(facts); });
                commandTables.forEach(table => { if (table.host.closest('details') === details) table.build(); });
              };
              document.addEventListener('toggle', event => { if (event.target.tagName === 'DETAILS' && event.target.open) buildCommands(event.target); }, true);
              document.querySelectorAll('details[open]').forEach(buildCommands);

              // Screenshot zoom. Without the dialog element the thumbnail stays a plain link to the full image.
              const lightbox = document.getElementById('tl-lightbox');
              if (lightbox && typeof lightbox.showModal === 'function') {
                const image = lightbox.querySelector('img');
                document.addEventListener('click', event => {
                  const trigger = event.target.closest ? event.target.closest('[data-zoom]') : null;
                  if (!trigger || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
                  const source = trigger.querySelector('img');
                  const address = trigger.getAttribute('href') || (source && source.getAttribute('src'));
                  if (!address) return;
                  event.preventDefault();
                  image.src = address;
                  image.alt = source ? source.alt : '';
                  lightbox.showModal();
                });
                lightbox.addEventListener('click', event => { if (event.target === lightbox) lightbox.close(); });
              }

              document.querySelectorAll('table[data-sortable]').forEach(table => {
                const body = table.tBodies[0];
                table.querySelectorAll('th[data-sort-type] .tl-sort').forEach(button => {
                  const header = button.closest('th');
                  const index = Array.from(header.parentElement.children).indexOf(header);
                  button.addEventListener('click', () => {
                    const ascending = header.getAttribute('aria-sort') !== 'ascending';
                    table.querySelectorAll('th[aria-sort]').forEach(other => other.removeAttribute('aria-sort'));
                    header.setAttribute('aria-sort', ascending ? 'ascending' : 'descending');
                    const numeric = header.dataset.sortType === 'number';
                    const value = row => row.children[index]?.dataset.sortValue ?? row.children[index]?.textContent ?? '';
                    Array.from(body.rows)
                      .sort((left, right) => {
                        const a = value(left);
                        const b = value(right);
                        const result = numeric ? Number(a) - Number(b) : a.localeCompare(b);
                        return ascending ? result : -result;
                      })
                      .forEach(row => body.append(row));
                  });
                });
              });

              const reveal = id => {
                let target = null;
                const command = /^(.*)tl-cmd-(\\d+)$/.exec(id);
                if (command) commandTables.forEach(table => { if (table.prefix === command[1]) table.show(command[2]); });
                try { target = document.getElementById(decodeURIComponent(id)); } catch (ignored) { target = null; }
                if (!target) return;
                flowResets.forEach(reset => reset(target));
                for (let node = target; node; node = node.parentElement) {
                  if (node.tagName === 'DETAILS') node.open = true;
                }
                const own = target.querySelector(':scope > details');
                if (own) own.open = true;
                target.scrollIntoView({block: 'start'});
              };
              const revealHash = () => { if (location.hash) reveal(location.hash.slice(1)); };
              addEventListener('hashchange', revealHash);
              // Following the same reference twice does not change the hash, so the click is handled as well.
              document.addEventListener('click', event => {
                const link = event.target.closest ? event.target.closest('a[href^="#"]') : null;
                if (link && link.getAttribute('href').length > 1) setTimeout(() => reveal(link.getAttribute('href').slice(1)), 0);
              });
              revealHash();

              let openedForPrint = [];
              addEventListener('beforeprint', () => {
                openedForPrint = Array.from(document.querySelectorAll('details:not([open])'));
                openedForPrint.forEach(details => { details.open = true; buildCommands(details); });
              });
              addEventListener('afterprint', () => {
                openedForPrint.forEach(details => { details.open = false; });
                openedForPrint = [];
              });
            })();
            """;

    private static final String LEGACY = """
            (() => {
              const root = document.documentElement;
              root.classList.add('report-enhanced');

              const updateDetailsButton = (button, expanded) => {
                button.setAttribute('aria-expanded', String(expanded));
                button.textContent = expanded ? 'Hide attributes' : 'Show attributes';
              };
              document.querySelectorAll('.details-toggle').forEach(button => {
                const row = document.getElementById(button.getAttribute('aria-controls'));
                const details = row?.querySelector('.event-attributes');
                if (!row || !details) return;
                row.classList.add('is-collapsed');
                details.open = false;
                updateDetailsButton(button, false);
                button.addEventListener('click', () => {
                  const expanded = button.getAttribute('aria-expanded') !== 'true';
                  row.classList.toggle('is-collapsed', !expanded);
                  details.open = expanded;
                  updateDetailsButton(button, expanded);
                  requestAnimationFrame(refreshScrollProxy);
                });
                details.addEventListener('toggle', () => {
                  row.classList.toggle('is-collapsed', !details.open);
                  updateDetailsButton(button, details.open);
                  requestAnimationFrame(refreshScrollProxy);
                });
              });

              const proxy = document.createElement('div');
              proxy.className = 'timeline-scroll-proxy';
              proxy.setAttribute('role', 'scrollbar');
              proxy.setAttribute('aria-label', 'Horizontal timeline scroll');
              proxy.setAttribute('aria-orientation', 'horizontal');
              proxy.tabIndex = 0;
              const proxyContent = document.createElement('div');
              proxyContent.className = 'timeline-scroll-proxy-content';
              proxy.append(proxyContent);
              document.body.append(proxy);

              const timelines = Array.from(document.querySelectorAll('.timeline-wrap'));
              let activeTimeline = null;
              let synchronizing = false;

              const maximumScroll = element => Math.max(0, element.scrollWidth - element.clientWidth);
              const scrollRatio = element => {
                const maximum = maximumScroll(element);
                return maximum === 0 ? 0 : element.scrollLeft / maximum;
              };

              const visibleHeight = rect => Math.max(0,
                Math.min(innerHeight, rect.bottom) - Math.max(0, rect.top));
              const chooseTimeline = () => timelines
                .filter(timeline => timeline.scrollWidth > timeline.clientWidth + 1)
                .map(timeline => ({timeline, rect: timeline.getBoundingClientRect()}))
                .filter(entry => entry.rect.bottom > 0 && entry.rect.top < innerHeight)
                .sort((left, right) => {
                  const height = visibleHeight(right.rect) - visibleHeight(left.rect);
                  if (height !== 0) return height;
                  return Math.abs(left.rect.top) - Math.abs(right.rect.top);
                })[0];

              function refreshScrollProxy() {
                timelines.forEach(timeline => timeline.style.setProperty(
                  '--timeline-visible-width', `${timeline.clientWidth}px`));
                const selected = chooseTimeline();
                activeTimeline = selected?.timeline || null;
                if (!selected) {
                  proxy.hidden = true;
                  document.body.classList.remove('has-scroll-proxy');
                  return;
                }
                const left = Math.max(8, selected.rect.left);
                const right = Math.min(innerWidth - 8, selected.rect.right);
                proxy.style.left = `${left}px`;
                proxy.style.width = `${Math.max(0, right - left)}px`;
                proxyContent.style.width = `${activeTimeline.scrollWidth}px`;
                synchronizing = true;
                proxy.scrollLeft = scrollRatio(activeTimeline) * maximumScroll(proxy);
                synchronizing = false;
                proxy.setAttribute('aria-valuemin', '0');
                proxy.setAttribute('aria-valuemax', String(
                  Math.max(0, activeTimeline.scrollWidth - activeTimeline.clientWidth)));
                proxy.setAttribute('aria-valuenow', String(Math.round(activeTimeline.scrollLeft)));
                proxy.setAttribute('aria-controls', activeTimeline.id);
                proxy.dataset.activeTimeline = activeTimeline.id;
                proxy.hidden = false;
                document.body.classList.add('has-scroll-proxy');
              }

              proxy.addEventListener('scroll', () => {
                if (!activeTimeline || synchronizing) return;
                synchronizing = true;
                activeTimeline.scrollLeft = scrollRatio(proxy) * maximumScroll(activeTimeline);
                proxy.setAttribute('aria-valuenow', String(Math.round(proxy.scrollLeft)));
                synchronizing = false;
              }, {passive: true});
              timelines.forEach(timeline => timeline.addEventListener('scroll', () => {
                if (timeline !== activeTimeline || synchronizing) return;
                synchronizing = true;
                proxy.scrollLeft = scrollRatio(timeline) * maximumScroll(proxy);
                proxy.setAttribute('aria-valuenow', String(Math.round(timeline.scrollLeft)));
                synchronizing = false;
              }, {passive: true}));
              addEventListener('scroll', refreshScrollProxy, {passive: true});
              addEventListener('resize', refreshScrollProxy, {passive: true});
              document.addEventListener('toggle', () => requestAnimationFrame(refreshScrollProxy), true);
              if ('ResizeObserver' in window) {
                const observer = new ResizeObserver(refreshScrollProxy);
                timelines.forEach(timeline => {
                  observer.observe(timeline);
                  const table = timeline.querySelector('table');
                  if (table) observer.observe(table);
                });
              }
              addEventListener('hashchange', () => {
                const target = document.getElementById(location.hash.slice(1));
                if (target?.classList.contains('event-details-row')) {
                  target.previousElementSibling?.querySelector('.details-toggle')?.click();
                }
              });
              refreshScrollProxy();
            })();
            """;
}
