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

              document.querySelectorAll('table.tl-steps').forEach(table => {
                const rows = Array.from(table.querySelectorAll('tbody tr.tl-row'));
                const byId = new Map(rows.map(row => [row.id, row]));
                const collapsed = new Set(rows.filter(row => row.dataset.collapsed === 'true').map(row => row.id));
                let filter = 'all';
                const ancestors = row => (row.dataset.parents || '').split(' ').filter(Boolean);
                const matches = row => filter === 'all'
                  || (filter === 'failures' && row.dataset.failed === 'true')
                  || (filter === 'retries' && row.dataset.retried === 'true')
                  || (filter === 'network' && row.dataset.network === 'true');
                const render = () => {
                  const visible = new Set();
                  if (filter !== 'all') {
                    rows.filter(matches).forEach(row => {
                      visible.add(row.id);
                      ancestors(row).forEach(id => visible.add(id));
                    });
                  }
                  rows.forEach(row => {
                    row.classList.toggle('is-filtered', filter !== 'all' && !visible.has(row.id));
                    row.classList.toggle('is-hidden', filter === 'all' && ancestors(row).some(id => collapsed.has(id)));
                  });
                  table.querySelectorAll('.tl-toggle[aria-controls]').forEach(toggle => {
                    toggle.setAttribute('aria-expanded', String(filter !== 'all' || !collapsed.has(toggle.closest('tr').id)));
                  });
                };
                table.querySelectorAll('.tl-toggle[aria-controls]').forEach(toggle => {
                  toggle.addEventListener('click', () => {
                    const id = toggle.closest('tr').id;
                    if (collapsed.has(id)) collapsed.delete(id); else collapsed.add(id);
                    if (filter !== 'all') setFilter('all');
                    render();
                  });
                });
                const chips = Array.from(document.querySelectorAll(`.tl-chip[data-table="${table.id}"]`));
                const setFilter = value => {
                  filter = value;
                  chips.forEach(chip => chip.setAttribute('aria-pressed', String(chip.dataset.filter === value)));
                };
                chips.forEach(chip => chip.addEventListener('click', () => { setFilter(chip.dataset.filter); render(); }));
                byId.size && render();
              });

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

              const revealHash = () => {
                if (!location.hash) return;
                let target = null;
                try { target = document.getElementById(decodeURIComponent(location.hash.slice(1))); } catch (ignored) { target = null; }
                for (let node = target; node; node = node.parentElement) {
                  if (node.tagName === 'DETAILS') node.open = true;
                }
                if (target) target.scrollIntoView({block: 'start'});
              };
              addEventListener('hashchange', revealHash);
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
