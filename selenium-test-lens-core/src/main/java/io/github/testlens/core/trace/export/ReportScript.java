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
                      if (query !== '' && !(node.dataset.search || '').includes(query)) return;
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
              document.querySelectorAll('table.tl-telemetry-table, table.tl-command-table').forEach(table => {
                const rows = Array.from(table.tBodies[0].rows);
                const chips = Array.from(document.querySelectorAll(`[data-telemetry="${table.id}"]`));
                const input = document.querySelector(`[data-telemetry-search="${table.id}"]`);
                let filter = 'all';
                let query = '';
                const apply = () => rows.forEach(row => {
                  row.hidden = (filter === 'failed' && row.dataset.failed !== 'true')
                    || (filter !== 'all' && filter !== 'failed' && !(row.dataset.tags || '').split(' ').includes(filter))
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
                openedForPrint.forEach(details => { details.open = true; });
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
