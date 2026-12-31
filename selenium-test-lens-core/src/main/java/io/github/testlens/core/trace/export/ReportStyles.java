package io.github.testlens.core.trace.export;

/**
 * Embedded CSS of the HTML reports: theme tokens for LIGHT, DARK and AUTO, the answer-first layout, the legacy
 * sections kept under "Technical details", responsive rules down to 375 px and print rules.
 */
final class ReportStyles {
    private ReportStyles() {}

    private static final String LIGHT = "color-scheme:light;"
            + "--page:#f4f5f7;--card:#ffffff;--border:#e3e6ea;--border-soft:#edeff2;--text:#18202e;--muted:#5b6472;"
            + "--link:#1a6bf5;--focus:#1a6bf5;--tint:#fafbfc;--code-bg:#f4f5f7;--code-text:#18202e;"
            + "--fail-text:#b42318;--fail-bg:#fdecea;--pass-text:#1f7a3d;--pass-bg:#e8f5ec;--retry-text:#9a5b00;--retry-bg:#fff4e0;"
            + "--skip-text:#4f5866;--skip-bg:#eef0f3;--info-text:#1a55c4;--info-bg:#e8f0fe;"
            + "--bar-pass:#3a9d5d;--bar-fail:#d64545;--bar-retry:#e0a030;--bar-net:#1a6bf5;--bar-skip:#9aa3af;--bar-track:#eef0f3;"
            + "--row-fail:#fef6f5;--row-hover:#f8f9fb;--btn-strong-bg:#18202e;--btn-strong-text:#ffffff;"
            + "--chip-on-bg:#18202e;--chip-on-text:#ffffff;--shadow:0 1px 2px rgba(24,32,46,.04);"
            + "--logo-navy:#18202e;--logo-blue:#1a6bf5;--logo-ring:#d5dae1;--logo-iris:#2b3445;--logo-pupil:#0b1018;--logo-glint:#ffffff;"
            + "--bg:#f4f5f7;--panel:#ffffff;--panel-muted:#f8f9fa;--accent:#1a6bf5;--success:#3a9d5d;--warning:#e0a030;"
            + "--danger:#d64545;--info:#1a6bf5;--code-muted:#5b6472;--code-link:#1662e8;--code-border:#e3e6ea;--heading:#18202e;"
            + "--success-bg:#e8f5ec;--success-border:#b7dec3;--success-text:#1f7a3d;--danger-bg:#fdecea;--danger-border:#f4c2bc;"
            + "--danger-text:#b42318;--warning-bg:#fff4e0;--warning-border:#f2d29b;--warning-text:#9a5b00;--info-bg-legacy:#e8f0fe;"
            + "--info-border:#b9cff8;--badge-bg:#eef0f3;--badge-text:#3a4350;--type-bg:#eef0f3;--type-text:#3a4350;"
            + "--category-bg:#eef0f3;--category-text:#3a4350;--network-bg:#e8f0fe;--network-text:#1a55c4;--evidence-bg:#f1ecfb;"
            + "--evidence-text:#5b3ba6;--artifact-bg:#e8f4f6;--artifact-text:#155e6b;--table-head:#f8f9fa;--table-head-text:#5b6472;";

    private static final String DARK = "color-scheme:dark;"
            + "--page:#0f141b;--card:#161c24;--border:#2a323d;--border-soft:#222a34;--text:#e6eaf0;--muted:#a0a9b6;"
            + "--link:#6ea2ff;--focus:#6ea2ff;--tint:#131920;--code-bg:#10151c;--code-text:#e6eaf0;"
            + "--fail-text:#ff9b91;--fail-bg:#3a1c1c;--pass-text:#7bd69a;--pass-bg:#15301f;--retry-text:#f2c46b;--retry-bg:#3a2b10;"
            + "--skip-text:#c2c9d3;--skip-bg:#252c36;--info-text:#8db6ff;--info-bg:#18294a;"
            + "--bar-pass:#4cb572;--bar-fail:#e5604f;--bar-retry:#e8ae45;--bar-net:#5b92ff;--bar-skip:#7a8494;--bar-track:#232b36;"
            + "--row-fail:#2a1719;--row-hover:#1a212b;--btn-strong-bg:#e6eaf0;--btn-strong-text:#0f141b;"
            + "--chip-on-bg:#e6eaf0;--chip-on-text:#0f141b;--shadow:none;"
            + "--logo-navy:#e6eaf0;--logo-blue:#6ea2ff;--logo-ring:#4a5463;--logo-iris:#2b3445;--logo-pupil:#0b1018;--logo-glint:#ffffff;"
            + "--bg:#0f141b;--panel:#161c24;--panel-muted:#12171e;--accent:#6ea2ff;--success:#4cb572;--warning:#e8ae45;"
            + "--danger:#e5604f;--info:#5b92ff;--code-muted:#a0a9b6;--code-link:#6ea2ff;--code-border:#2a323d;--heading:#e6eaf0;"
            + "--success-bg:#15301f;--success-border:#2f5a3d;--success-text:#7bd69a;--danger-bg:#3a1c1c;--danger-border:#6a2e2e;"
            + "--danger-text:#ff9b91;--warning-bg:#3a2b10;--warning-border:#6a5020;--warning-text:#f2c46b;--info-bg-legacy:#18294a;"
            + "--info-border:#2e4c82;--badge-bg:#252c36;--badge-text:#c2c9d3;--type-bg:#252c36;--type-text:#c2c9d3;"
            + "--category-bg:#252c36;--category-text:#c2c9d3;--network-bg:#18294a;--network-text:#8db6ff;--evidence-bg:#2a2140;"
            + "--evidence-text:#cdb8ff;--artifact-bg:#14303a;--artifact-text:#9fdceb;--table-head:#12171e;--table-head-text:#a0a9b6;";

    static String css(HtmlReportTheme theme) {
        return themeVariables(theme == null ? HtmlReportTheme.AUTO : theme) + LAYOUT + LEGACY + FLOW + RESPONSIVE;
    }

    static String themeVariables(HtmlReportTheme theme) {
        return switch (theme) {
            case LIGHT -> ":root{" + LIGHT + "}";
            case DARK -> ":root{" + DARK + "}";
            case AUTO -> ":root{" + LIGHT + "}@media (prefers-color-scheme: dark){:root{" + DARK + "}}";
        };
    }

    private static final String LAYOUT = """
            *{box-sizing:border-box}html{-webkit-text-size-adjust:100%;min-width:0}
            body{margin:0;background:var(--page);color:var(--text);font:14px/1.5 Inter,system-ui,-apple-system,"Segoe UI",sans-serif;overflow-wrap:break-word}
            a{color:var(--link)}code,pre,.mono{font-family:"JetBrains Mono",ui-monospace,SFMono-Regular,Menlo,monospace}.mono{font-size:12.5px}code{font-size:12.5px}.muted{color:var(--muted)}
            :focus-visible{outline:2px solid var(--focus);outline-offset:2px}
            .tl-topbar{background:var(--card);border-bottom:1px solid var(--border)}
            .tl-topbar-inner{max-width:1240px;margin:0 auto;padding:14px 20px;display:flex;align-items:center;justify-content:space-between;gap:16px}
            .tl-crumbs{display:flex;align-items:center;gap:12px;min-width:0;flex-wrap:wrap}
            .tl-brand{display:inline-flex;align-items:center;gap:8px;font-size:17px;font-weight:700;color:var(--logo-navy);white-space:nowrap;text-decoration:none}
            .tl-word-lens{color:var(--logo-blue)}.tl-logo{display:block;flex:none}
            .tl-logo-navy,.tl-logo-blue{fill:none;stroke-width:2.6;stroke-linecap:round}.tl-logo-navy{stroke:var(--logo-navy)}.tl-logo-blue{stroke:var(--logo-blue)}
            .tl-logo-ring{fill:none;stroke:var(--logo-ring);stroke-width:2.2}.tl-logo-arc{fill:none;stroke:var(--logo-blue);stroke-width:2.2}
            .tl-logo-iris{fill:var(--logo-iris)}.tl-logo-pupil{fill:var(--logo-pupil)}.tl-logo-glint{fill:var(--logo-glint)}
            .tl-sep{color:var(--muted)}.tl-crumb{color:var(--muted);overflow-wrap:anywhere}.tl-crumb-suite{color:var(--link)}a.tl-crumb{text-decoration:none}a.tl-crumb:hover{text-decoration:underline}
            .tl-actions{display:flex;gap:8px;flex-wrap:wrap;justify-content:flex-end}
            .tl-btn{appearance:none;display:inline-flex;align-items:center;gap:6px;padding:9px 14px;border:1px solid var(--border);border-radius:8px;background:var(--card);color:var(--text);font:inherit;font-size:13px;font-weight:500;line-height:1.2;text-decoration:none;cursor:pointer;white-space:nowrap}
            .tl-btn:hover{background:var(--row-hover)}.tl-btn-strong{background:var(--btn-strong-bg);border-color:var(--btn-strong-bg);color:var(--btn-strong-text);font-weight:600}.tl-btn-strong:hover{background:var(--btn-strong-bg);opacity:.9}
            html:not(.report-enhanced) .tl-js-only{display:none!important}.tl-sr{position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0 0 0 0);white-space:nowrap}
            .tl-main{max-width:1240px;margin:0 auto;padding:28px 20px 56px}
            .tl-header{margin:0 0 22px}.tl-title-row{display:flex;align-items:center;gap:14px;flex-wrap:wrap}
            .tl-header h1{margin:0;font-size:26px;line-height:1.25;font-weight:700;overflow-wrap:anywhere}
            .tl-pill{display:inline-flex;align-items:center;gap:6px;padding:4px 11px;border-radius:999px;font-size:12px;font-weight:700;letter-spacing:.05em;text-transform:uppercase;white-space:nowrap}
            .tl-pill svg{width:12px;height:12px;flex:none}.tl-pill.failed{color:var(--fail-text);background:var(--fail-bg)}.tl-pill.passed{color:var(--pass-text);background:var(--pass-bg)}
            .tl-pill.skipped,.tl-pill.started{color:var(--skip-text);background:var(--skip-bg)}.tl-pill.flaky{color:var(--retry-text);background:var(--retry-bg)}
            .tl-meta{display:flex;flex-wrap:wrap;gap:4px 22px;margin:10px 0 0;padding:0;list-style:none;color:var(--muted);font-size:13px}.tl-meta strong{color:var(--text);font-weight:600}.tl-meta .tl-meta-retry{color:var(--retry-text)}
            .tl-panel{background:var(--card);border:1px solid var(--border);border-radius:12px;box-shadow:var(--shadow);min-width:0}
            .tl-panel-body{padding:20px}.tl-h2{margin:0;font-size:16px;font-weight:700;line-height:1.3}
            .tl-why{display:grid;grid-template-columns:minmax(0,1.15fr) minmax(0,1fr);overflow:hidden}
            .tl-why-main{padding:24px 24px 26px;min-width:0}.tl-why-side{padding:20px;background:var(--tint);border-left:1px solid var(--border);min-width:0}
            .tl-eyebrow{margin:0 0 8px;font-size:12px;font-weight:600;letter-spacing:.08em;text-transform:uppercase;color:var(--muted)}
            .tl-sentence{margin:0 0 20px;font-size:20px;line-height:1.4;font-weight:500;overflow-wrap:anywhere}.tl-hl,.tl-fail-text{color:var(--fail-text)}
            .tl-facts{display:grid;grid-template-columns:minmax(120px,150px) minmax(0,1fr);gap:12px 16px;margin:0 0 18px}.tl-facts dt{color:var(--muted)}.tl-facts dd{margin:0;min-width:0;overflow-wrap:anywhere}
            .tl-fact-note{color:var(--muted);font-family:"JetBrains Mono",ui-monospace,SFMono-Regular,Menlo,monospace;font-size:12.5px}.tl-fact-caveat{display:block;margin-top:3px;color:var(--muted);font-size:12px}
            .tl-code{margin:0;padding:12px 14px;border-radius:8px;background:var(--code-bg);color:var(--code-text);font-size:12.5px;line-height:1.6;white-space:pre-wrap;overflow-wrap:anywhere}
            .tl-stack{margin-top:10px}.tl-stack>summary{cursor:pointer;color:var(--muted);font-size:13px}.tl-stack pre{margin:8px 0 0;max-height:360px;overflow:auto;white-space:pre}
            .tl-shot-head{display:flex;align-items:center;justify-content:space-between;gap:12px;margin:0 0 12px;min-height:38px}.tl-shot-head h2{margin:0;font-size:13px;font-weight:600}
            .tl-seg{display:inline-flex;padding:3px;border:1px solid var(--border);border-radius:9px;background:var(--page)}
            .tl-seg button{appearance:none;border:0;background:transparent;color:var(--text);font:inherit;font-size:13px;padding:6px 12px;border-radius:7px;cursor:pointer}.tl-seg button[aria-pressed="true"]{background:var(--card);box-shadow:0 1px 2px rgba(24,32,46,.14);font-weight:500}
            .tl-frame{border:1px solid var(--border);border-radius:8px;overflow:hidden;background:var(--card)}
            .tl-frame-bar{display:flex;align-items:center;gap:6px;padding:6px 10px;border-bottom:1px solid var(--border);background:var(--page);color:var(--muted);font-size:11px;min-height:26px}
            .tl-dot{width:7px;height:7px;border-radius:50%;background:var(--border);flex:none}.tl-frame-url{margin-left:8px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
            .tl-shot{display:block}.tl-shot[hidden]{display:none}.tl-shot img{display:block;width:100%;height:auto;max-height:440px;object-fit:contain;object-position:top;background:var(--card)}.tl-shot+.tl-shot{border-top:1px solid var(--border)}
            .tl-shot-caption{margin:10px 0 0;color:var(--muted);font-size:12.5px;overflow-wrap:anywhere}
            .tl-result{display:flex;flex-wrap:wrap;align-items:center;gap:8px 14px;padding:18px 22px}.tl-result p{margin:0;font-size:15px}
            .tl-grid{display:grid;grid-template-columns:minmax(0,1fr) 300px;grid-template-rows:auto auto 1fr;gap:20px;margin-top:20px;align-items:start}.tl-grid>.tl-steps-panel{grid-column:1;grid-row:1 / span 3}.tl-grid>.tl-flaky,.tl-grid>.tl-evidence-panel,.tl-grid>.tl-tech{grid-column:2}.tl-grid>.tl-tech[open]{grid-column:1 / -1;grid-row:4}.tl-side{display:grid;gap:20px;min-width:0}
            .tl-steps-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding:20px 20px 10px}
            .tl-chips{display:flex;gap:6px;flex-wrap:wrap}
            .tl-chip{appearance:none;display:inline-flex;align-items:center;gap:6px;padding:7px 13px;border:1px solid var(--border);border-radius:999px;background:var(--card);color:var(--text);font:inherit;font-size:13px;line-height:1.2;cursor:pointer}
            .tl-chip .tl-count{color:var(--muted)}.tl-chip[aria-pressed="true"]{background:var(--chip-on-bg);border-color:var(--chip-on-bg);color:var(--chip-on-text);font-weight:600}.tl-chip[aria-pressed="true"] .tl-count{color:inherit}
            .tl-steps-scroll{position:relative;overflow-x:auto;padding:0 20px 14px}
            .tl-steps{width:100%;min-width:660px;border-collapse:collapse;table-layout:fixed}
            .tl-steps th{padding:10px 8px;border-bottom:1px solid var(--border);color:var(--muted);font-size:12px;font-weight:500;letter-spacing:.06em;text-transform:uppercase;text-align:left;white-space:nowrap}
            .tl-steps td{padding:9px 8px;border-bottom:1px solid var(--border-soft);vertical-align:middle}.tl-steps tbody tr:last-child td{border-bottom:0}
            .tl-steps .c-name{width:44%}.tl-steps .c-status{width:16%}.tl-steps .c-time{width:9%;text-align:right;white-space:nowrap}.tl-steps .c-bar{width:31%;padding-left:14px}
            .tl-axis{display:flex;justify-content:space-between;gap:6px;letter-spacing:.04em;font-variant-numeric:tabular-nums}
            .tl-row.is-op.failed td{background:var(--row-fail)}.tl-row.is-step .c-name{font-weight:600}
            .tl-name{display:flex;align-items:flex-start;gap:8px;min-width:0;padding-left:calc(var(--depth,0) * 20px)}
            .tl-op-name{font-family:"JetBrains Mono",ui-monospace,SFMono-Regular,Menlo,monospace;font-size:12.5px;overflow-wrap:anywhere;min-width:0}
            .tl-status{font-size:13px;font-weight:500}.tl-status.passed{color:var(--pass-text)}.tl-status.failed{color:var(--fail-text)}.tl-status.retried,.tl-status.warning{color:var(--retry-text)}.tl-status.skipped,.tl-status.started,.tl-status.info{color:var(--muted)}
            .tl-time{font-size:13px;font-variant-numeric:tabular-nums}
            .tl-track{position:relative;height:8px;border-radius:4px;background:var(--bar-track);overflow:hidden}
            .tl-bar{position:absolute;top:0;bottom:0;min-width:6px;border-radius:4px;background:var(--bar-pass)}.tl-bar.failed{background:var(--bar-fail)}.tl-bar.retried{background:var(--bar-retry)}
            .tl-bar.network{background:var(--bar-net)}.tl-bar.skipped,.tl-bar.started,.tl-bar.unmeasured,.tl-bar.info{background:var(--bar-skip)}.tl-bar.warning{background:var(--bar-retry)}.tl-bar.is-step{opacity:.35}
            .tl-toggle{appearance:none;border:0;background:none;padding:0;margin:0;color:inherit;font:inherit;font-weight:600;cursor:pointer;display:inline-flex;align-items:center;gap:6px;text-align:left}
            .tl-chev{width:12px;height:12px;flex:none;transition:transform .15s}.tl-toggle[aria-expanded="false"] .tl-chev{transform:rotate(-90deg)}html:not(.report-enhanced) .tl-chev{display:none}
            .report-enhanced .tl-row.is-hidden,.report-enhanced .tl-row.is-filtered{display:none}
            .tl-attrs{min-width:0}.tl-attrs>summary{list-style:none;cursor:pointer}.tl-attrs>summary::-webkit-details-marker{display:none}.tl-attrs>summary:hover .tl-op-name{text-decoration:underline}
            .tl-attr-list{margin:8px 0 2px;display:grid;grid-template-columns:minmax(90px,max-content) minmax(0,1fr);gap:2px 12px;font-size:12px;font-weight:400;color:var(--muted)}.tl-attr-list dd{margin:0;color:var(--text);overflow-wrap:anywhere}
            .tl-row-shot{display:inline-flex;align-items:center;gap:6px;color:var(--muted);text-decoration:none;flex:none}.tl-row-thumb{display:block;width:44px;height:28px;object-fit:cover;object-position:top;border:1px solid var(--border);border-radius:4px}
            .tl-icon{width:14px;height:14px;flex:none}
            .tl-empty{margin:0;padding:6px 20px 20px;color:var(--muted)}
            .tl-flaky-stats{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin:16px 0 14px}.tl-stat strong{display:block;font-size:22px;font-weight:600;line-height:1.2}.tl-stat span{color:var(--muted);font-size:13px}.tl-stat.retry strong{color:var(--retry-text)}
            .tl-flaky-text{margin:0;font-size:13.5px}.tl-flaky-text+.tl-flaky-text{margin-top:6px}
            .tl-evidence{list-style:none;margin:14px 0 0;padding:0;display:grid;gap:10px}.tl-evidence li{display:flex;justify-content:space-between;align-items:baseline;gap:12px;font-size:13.5px}
            .tl-ev-status{white-space:nowrap;font-size:13px}.tl-ev-status.captured{color:var(--pass-text)}.tl-ev-status.failed{color:var(--fail-text)}.tl-ev-status.off{color:var(--muted)}
            .tl-tech{margin-top:0}.tl-tech>summary{list-style:none;cursor:pointer;padding:18px 20px;font-size:16px;font-weight:700;display:flex;align-items:center;gap:10px}
            .tl-tech>summary::-webkit-details-marker{display:none}.tl-tech>summary::before{content:"";flex:none;width:0;height:0;border-left:7px solid currentColor;border-top:5px solid transparent;border-bottom:5px solid transparent;transition:transform .15s}
            .tl-tech[open]>summary::before{transform:rotate(90deg)}.tl-tech-body{padding:0 20px 20px;display:grid;gap:16px;min-width:0}
            .tl-section{margin-top:20px}.tl-section-head{display:flex;align-items:baseline;justify-content:space-between;gap:12px;padding:20px 20px 12px}
            .tl-gallery-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:14px;padding:0 20px 20px}
            .tl-gallery-grid figure{margin:0;border:1px solid var(--border);border-radius:10px;overflow:hidden;background:var(--card);min-width:0}
            .tl-gallery-grid img{display:block;width:100%;aspect-ratio:16/10;object-fit:cover;object-position:top;background:var(--page)}
            .tl-gallery-grid figcaption{padding:9px 11px;font-size:12.5px;display:grid;gap:2px}.tl-gallery-grid figcaption strong{font-weight:600;overflow-wrap:anywhere}.tl-gallery-grid figcaption span{color:var(--muted)}
            .tl-gallery-links{margin:0;padding:0 20px 20px;list-style:none;display:grid;gap:8px}
            .tl-counts{margin:12px 0 0;font-size:14px;font-weight:500}.tl-counts .failed{color:var(--fail-text)}.tl-counts .flaky{color:var(--retry-text)}.tl-counts .passed{color:var(--pass-text)}.tl-counts .other{color:var(--muted)}
            .tl-stack-bar{display:flex;height:10px;margin:10px 0 0;border-radius:5px;overflow:hidden;background:var(--bar-track);max-width:640px}.tl-stack-bar span{display:block;height:100%}
            .tl-stack-bar .seg-passed{background:var(--bar-pass)}.tl-stack-bar .seg-flaky{background:var(--bar-retry)}.tl-stack-bar .seg-failed{background:var(--bar-fail)}.tl-stack-bar .seg-other{background:var(--bar-skip)}
            .tl-list{list-style:none;margin:0;padding:0}.tl-list>li{padding:12px 20px;border-top:1px solid var(--border-soft);display:grid;gap:3px;min-width:0}.tl-list>li:not(.tl-slow){grid-template-columns:minmax(0,1fr)}.tl-list-title>*,.tl-list .tl-sub,.tl-sentence,.tl-facts dd,.tl-crumbs>*,.tl-slow a,.tl-op-name,.tl-name span,.tl-gallery figcaption *{min-width:0;overflow-wrap:anywhere}
            .tl-list-title{display:flex;justify-content:space-between;gap:12px;flex-wrap:wrap;font-weight:600}.tl-list-title a{text-decoration:none}.tl-list-title a:hover{text-decoration:underline}.tl-list .tl-sub{color:var(--muted);font-size:13px}
            .tl-table-scroll{position:relative;overflow-x:auto;padding:0 20px 14px}.tl-table{width:100%;min-width:560px;border-collapse:collapse}
            .tl-table th{padding:10px 8px;border-bottom:1px solid var(--border);color:var(--muted);font-size:12px;font-weight:500;letter-spacing:.06em;text-transform:uppercase;text-align:left;white-space:nowrap}
            .tl-table td{padding:9px 8px;border-bottom:1px solid var(--border-soft);vertical-align:middle}.tl-table .num{text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}
            .tl-sort{appearance:none;border:0;background:none;padding:0;font:inherit;color:inherit;letter-spacing:inherit;text-transform:inherit;cursor:pointer}.tl-sort::after{content:"";display:inline-block;margin-left:5px;vertical-align:middle;border:4px solid transparent}
            th[aria-sort="ascending"] .tl-sort::after{border-bottom-color:currentColor;margin-bottom:4px}th[aria-sort="descending"] .tl-sort::after{border-top-color:currentColor;margin-top:4px}
            .tl-slow{display:grid;grid-template-columns:minmax(0,1fr) minmax(80px,38%) 70px;gap:12px;align-items:center}.tl-slow .tl-track{height:8px}.tl-slow .tl-bar{background:var(--bar-net)}
            .tl-two{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:20px;margin-top:20px}
            """;

    /** Test flow tree, diagnostic accordions, artifact figures, telemetry and the screenshot lightbox. */
    private static final String FLOW = """
            .tl-flow{min-width:0}.tl-flow-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding:20px 20px 12px}
            .tl-flow-embedded>.tl-flow-head{padding:14px 0 8px}.tl-h3{margin:0;font-size:13px;font-weight:600;color:var(--muted);letter-spacing:.04em;text-transform:uppercase}
            .tl-flow-tools{display:flex;align-items:center;gap:6px;flex-wrap:wrap}.tl-search input{appearance:none;width:240px;max-width:100%;padding:7px 12px;border:1px solid var(--border);border-radius:999px;background:var(--card);color:var(--text);font:inherit;font-size:13px}
            .tl-chip[disabled]{opacity:.5;cursor:default}
            .tl-tree{list-style:none;margin:0;padding:0}.tl-flow>.tl-tree{padding:0 12px 12px}.tl-flow-embedded>.tl-tree{padding:0}
            .tl-node{border-top:1px solid var(--border-soft);min-width:0}.tl-tree>.tl-node:first-child{border-top:0}
            .tl-node-body>.tl-tree{margin:6px 0 4px 9px;padding-left:12px;border-left:2px solid var(--border-soft)}
            .tl-node-sum{list-style:none;display:flex;align-items:center;justify-content:space-between;gap:12px;padding:9px 8px;border-radius:8px;cursor:pointer;min-width:0}
            .tl-node-sum::-webkit-details-marker{display:none}.tl-node-sum:hover{background:var(--row-hover)}
            .tl-node-main{display:flex;align-items:baseline;gap:8px;min-width:0;flex:1 1 auto}.tl-node-main .tl-chev{align-self:center}
            html .tl-node-sum .tl-chev{display:block;transform:rotate(-90deg)}html details[open]>.tl-node-sum .tl-chev{transform:none}
            .tl-kind{flex:none;font-size:11px;font-weight:600;letter-spacing:.05em;text-transform:uppercase;color:var(--muted);min-width:58px}
            .tl-node-name{min-width:0;overflow-wrap:anywhere;font-weight:500}.tl-node.is-step>details>.tl-node-sum .tl-node-name,.tl-node.is-test>details>.tl-node-sum .tl-node-name,.tl-node.is-attempt>details>.tl-node-sum .tl-node-name,.tl-node.is-group>details>.tl-node-sum .tl-node-name{font-weight:600}
            .tl-node-name.tl-op-name{font-family:"JetBrains Mono",ui-monospace,SFMono-Regular,Menlo,monospace;font-size:12.5px;font-weight:400}
            .tl-node-note{color:var(--muted);font-size:12.5px;min-width:0;overflow-wrap:anywhere}
            .tl-node-meta{display:flex;align-items:center;gap:10px;flex:none;flex-wrap:wrap;justify-content:flex-end}
            .tl-counter{display:inline-flex;align-items:center;gap:4px;padding:2px 8px;border-radius:999px;background:var(--skip-bg);color:var(--skip-text);font-size:12px;white-space:nowrap}
            .tl-node-meta .tl-track{flex:none;width:110px}.tl-node-meta .tl-time{min-width:52px;text-align:right}
            .tl-counter.has-failed{background:var(--fail-bg);color:var(--fail-text)}.tl-counter svg{width:13px;height:13px}
            .tl-node.failed>details>.tl-node-sum,.tl-node.error>details>.tl-node-sum{background:var(--row-fail)}
            .tl-node-body{padding:2px 8px 12px 28px;min-width:0}.tl-node.is-test>details>.tl-node-body,.tl-node.is-attempt>details>.tl-node-body{padding-left:16px}
            .tl-node-empty{margin:6px 0;color:var(--muted);font-size:13px}
            .tl-node-error{margin:8px 0;padding:10px 12px;border-left:3px solid var(--fail-text);border-radius:6px;background:var(--fail-bg);color:var(--text);overflow-wrap:anywhere}
            .tl-node-error p{margin:0}.tl-node-error p+p{margin-top:4px}.tl-exception-type{color:var(--fail-text);font-weight:600}.tl-root-label{color:var(--muted);font-size:12px;text-transform:uppercase;letter-spacing:.05em;margin-right:4px}
            .tl-op-facts{display:grid;grid-template-columns:minmax(110px,max-content) minmax(0,1fr);gap:4px 14px;margin:6px 0 8px;font-size:13px}
            .tl-op-facts dt{color:var(--muted)}.tl-op-facts dd{margin:0;min-width:0;overflow-wrap:anywhere}
            .tl-observed h4,.tl-node-shots h4,.tl-diag h4{margin:10px 0 4px;font-size:12px;font-weight:600;letter-spacing:.05em;text-transform:uppercase;color:var(--muted)}
            .tl-diags{display:grid;gap:6px;margin-top:8px}.tl-diags:empty{display:none}
            .tl-diag,.tl-unassigned{border:1px solid var(--border-soft);border-radius:8px;background:var(--tint);min-width:0}
            .tl-diag>summary,.tl-unassigned>summary,:is(.tl-telemetry,.tl-command-axis)>summary{cursor:pointer;padding:8px 12px;font-size:13px;font-weight:600}
            .tl-diag[open]>summary,.tl-unassigned[open]>summary{border-bottom:1px solid var(--border-soft)}
            .tl-diag>:not(summary),.tl-unassigned>:not(summary){margin-left:12px;margin-right:12px}.tl-diag>:last-child,.tl-unassigned>:last-child{margin-bottom:10px}
            .tl-diag-count{margin-left:6px;color:var(--muted);font-weight:400}.tl-diag-note{margin:8px 0;color:var(--muted);font-size:12.5px}
            .tl-unassigned{margin:4px 20px 20px}.tl-flow-embedded>.tl-unassigned{margin:8px 0}
            .tl-net-list,.tl-states{list-style:none;margin:8px 0;padding:0;display:grid;gap:4px;font-size:13px}
            .tl-net,.tl-states li{display:flex;align-items:baseline;gap:8px;flex-wrap:wrap;min-width:0}.tl-net code{overflow-wrap:anywhere;min-width:0}
            .tl-net-time{flex:none;min-width:66px;color:var(--muted);font-variant-numeric:tabular-nums;font-size:12.5px}.tl-net-type,.tl-net-note{color:var(--muted);font-size:12.5px}
            .tl-net-details{flex-basis:100%;margin:2px 0 6px 74px;font-size:12.5px}.tl-net-details>summary,.tl-net-part>summary{cursor:pointer;color:var(--muted)}
            .tl-net-details[open]>summary{margin-bottom:6px}.tl-net-part{margin:4px 0}.tl-net-part>.tl-code{margin-top:4px;max-height:420px;overflow:auto}
            .tl-ref{margin-left:auto;font-size:12px;color:var(--muted)}.tl-states-gap{color:var(--muted);font-style:italic}.tl-states-end{font-weight:600;color:var(--fail-text)}
            .tl-shot-row{display:flex;gap:12px;flex-wrap:wrap;margin:8px 0}
            .tl-figure{margin:0;border:1px solid var(--border);border-radius:10px;overflow:hidden;background:var(--card);min-width:0}
            .tl-figure.is-thumb{width:260px;max-width:100%}.tl-figure img{display:block;width:100%;aspect-ratio:16/10;object-fit:cover;object-position:top;background:var(--page)}
            .tl-figure figcaption{padding:8px 10px;font-size:12.5px;display:grid;gap:2px}.tl-figure figcaption strong{font-weight:600;overflow-wrap:anywhere}.tl-figure figcaption span{color:var(--muted)}
            .tl-zoom{appearance:none;display:block;width:100%;padding:0;border:0;background:none;cursor:zoom-in}
            .tl-artifact-missing{margin:8px 10px;font-size:13px}.tl-artifact-reason{color:var(--muted);font-size:12.5px}.tl-why-side .tl-artifact-missing{margin:0 0 10px}
            .tl-why-jump{margin:14px 0 0;font-size:13px}.tl-causes{margin:0;padding-left:18px}.tl-causes li{overflow-wrap:anywhere}
            .tl-attempt-why{margin:8px 0 4px;padding:14px 16px;border:1px solid var(--border);border-radius:10px;background:var(--card)}.tl-attempt-why .tl-sentence{font-size:16px;margin-bottom:12px}.tl-attempt-why .tl-facts{margin-bottom:0}
            .tl-capture-note{padding:18px 20px;border-left:4px solid var(--warning)}.tl-capture-note h2{margin:0 0 6px;font-size:16px}.tl-capture-note p{margin:0 0 12px;color:var(--muted)}.tl-capture-note .tl-facts{margin:0}
            .tl-node .tl-capture-note{margin-top:10px;box-shadow:none;padding:12px 14px}.tl-node .tl-capture-note h2{font-size:13px}
            :is(.tl-telemetry,.tl-command-axis)>summary{padding:18px 20px;font-size:16px;font-weight:700}.tl-telemetry-body{padding:0 0 6px}.tl-telemetry-body>.tl-diag-note,.tl-telemetry-body>.tl-flow-tools{margin:0 20px 12px}
            .tl-node :is(.tl-telemetry,.tl-command-axis){margin-top:10px;box-shadow:none}.tl-node :is(.tl-telemetry,.tl-command-axis)>summary{padding:10px 14px;font-size:13px}
            :is(.tl-telemetry-table,.tl-command-table,.tl-phase-table) td,:is(.tl-telemetry-table,.tl-command-table,.tl-phase-table) th{padding:6px 8px;border-bottom:1px solid var(--border-soft);text-align:left;font-size:13px;vertical-align:baseline}:is(.tl-telemetry-table,.tl-command-table,.tl-phase-table) th{color:var(--muted);font-weight:500;font-size:12px}
            :is(.tl-telemetry-table,.tl-command-table,.tl-phase-table) code{overflow-wrap:anywhere}:is(.tl-telemetry-table,.tl-command-table,.tl-phase-table) tr[hidden]{display:none}
            .tl-node:target>details>.tl-node-sum,.tl-net:target,:is(.tl-telemetry-table,.tl-command-table,.tl-phase-table) tr:target>td{outline:2px solid var(--focus);outline-offset:-2px;border-radius:6px}
            .tl-flow.hide-diagnostics .tl-diags,.tl-flow.hide-diagnostics .tl-unassigned,.tl-flow.hide-diagnostics :is(.tl-telemetry,.tl-command-axis){display:none}
            .tl-flow.hide-network [data-diag="network"],.tl-flow.hide-network .tl-telemetry{display:none}
            .report-enhanced .tl-node.is-filtered{display:none}
            .tl-command-list{max-height:420px;overflow:auto}.tl-command-target{color:var(--muted)}.tl-chev-mask{display:inline-block;background:currentColor;-webkit-mask:var(--chev) center/contain no-repeat;mask:var(--chev) center/contain no-repeat;--chev:url(\"data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 12 12'%3E%3Cpath d='M3 4.5l3 3 3-3' fill='none' stroke='%23000' stroke-width='1.6' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E\")}.tl-command-gap{padding:10px 12px;background:var(--tint)}.report-enhanced .tl-command-data{display:none}.tl-command-data{margin:0 20px 12px}.tl-command-data pre{max-height:420px;overflow:auto;font-size:12px;tab-size:4}
            .tl-command-group td{background:var(--tint)}.tl-command-group button,.tl-command-more button{font:inherit;font-size:12.5px;cursor:pointer;border:1px solid var(--border);border-radius:8px;background:var(--card);color:inherit;padding:3px 9px}.tl-command-more{margin:8px 0;display:flex;gap:10px;align-items:center;font-size:12.5px;color:var(--muted)}.tl-command-table tr.is-target>td{outline:2px solid var(--focus);outline-offset:-2px}.tl-command-code{color:var(--muted);font-size:12px;overflow-wrap:anywhere}
            .tl-command-table td:nth-child(2){min-width:220px}.tl-node .tl-timing{margin-top:10px;box-shadow:none}.tl-phase-table{margin-top:14px}
            .tl-command-note p{margin:0 0 6px}
            .tl-lightbox{max-width:min(96vw,1600px);max-height:94vh;padding:12px;border:1px solid var(--border);border-radius:12px;background:var(--card);color:var(--text)}
            .tl-lightbox::backdrop{background:rgba(8,12,18,.72)}.tl-lightbox form{display:flex;justify-content:flex-end;margin:0 0 8px}.tl-lightbox img{display:block;max-width:100%;max-height:calc(94vh - 80px);margin:0 auto}
            .tl-artifact-table .artifact-thumb{display:block;margin-top:6px;max-width:160px;height:auto;border:1px solid var(--border);border-radius:6px}
            @media (max-width:640px){.tl-flow-head{padding:16px 14px 10px}.tl-flow>.tl-tree{padding:0 6px 10px}.tl-node-sum{flex-wrap:wrap}.tl-node-meta{flex:1 1 100%;min-width:0;justify-content:flex-start;padding-left:20px}.tl-node-body{padding-left:14px}.tl-kind{min-width:0}
            .tl-op-facts{grid-template-columns:minmax(0,1fr);gap:0}.tl-op-facts dd{margin-bottom:6px}.tl-search input{width:100%}.tl-node-meta .tl-track{display:none}.tl-unassigned{margin:4px 14px 14px}.tl-figure.is-thumb{width:100%}}
            @media print{.tl-flow-tools{display:none!important}.report-enhanced .tl-node.is-filtered{display:list-item}.tl-flow.hide-diagnostics .tl-diags,.tl-flow.hide-network [data-diag="network"]{display:grid}.tl-lightbox{display:none}}
            """;

    private static final String LEGACY = """
            .tl-tech-body>section,.tl-legacy>section{min-width:0;margin:0;padding:16px;border:1px solid var(--border);border-radius:10px;background:var(--panel-muted)}
            .tl-tech-body h2,.tl-legacy h2{margin:0 0 12px;font-size:15px}.tl-tech-body h3,.tl-legacy h3{margin:16px 0 8px;font-size:14px;color:var(--heading)}
            .session-detail{min-width:0;margin:0 0 16px;padding:16px;border:1px solid var(--border);border-radius:10px;background:var(--panel-muted)}.session-detail h3{margin:0;font-size:16px}
            .session-detail>section{min-width:0;margin:14px 0;padding:14px;background:var(--panel);border:1px solid var(--border);border-radius:8px}
            .metadata-grid,.cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(170px,1fr));gap:10px}.meta,.card{min-width:0;padding:10px 12px;border:1px solid var(--border);border-radius:8px;background:var(--panel)}
            .meta span,.card span{display:block;color:var(--muted);font-size:12px}.meta strong,.card strong{display:block;margin-top:2px;overflow-wrap:anywhere}
            .badge{display:inline-flex;align-items:center;gap:4px;margin:0 4px 0 0;padding:2px 8px;border-radius:999px;font-size:12px;font-weight:700;white-space:nowrap;border:1px solid transparent}
            .status.passed{background:var(--success-bg);border-color:var(--success-border);color:var(--success-text)}.status.failed{background:var(--danger-bg);border-color:var(--danger-border);color:var(--danger-text)}
            .status.warning{background:var(--warning-bg);border-color:var(--warning-border);color:var(--warning-text)}.status.skipped,.status.info{background:var(--badge-bg);color:var(--badge-text)}
            .status.started{background:var(--info-bg-legacy);border-color:var(--info-border);color:var(--info-text)}.type{background:var(--type-bg);color:var(--type-text)}.category{background:var(--category-bg);color:var(--category-text)}
            .category-network{background:var(--network-bg);color:var(--network-text)}.category-evidence{background:var(--evidence-bg);color:var(--evidence-text)}.artifact{background:var(--artifact-bg);color:var(--artifact-text)}
            .table-wrap{max-width:100%;overflow:auto;border:1px solid var(--border);border-radius:8px;background:var(--panel)}.timeline-wrap{max-height:min(70vh,720px);scrollbar-gutter:stable}
            .table-wrap table{width:100%;border-collapse:collapse}.table-wrap th,.table-wrap td{padding:8px 9px;border-bottom:1px solid var(--border-soft);vertical-align:top;text-align:left}
            .table-wrap tr:hover>td{background:var(--row-hover)}.table-wrap th{position:sticky;top:0;background:var(--table-head);color:var(--table-head-text);font-size:12px;text-transform:uppercase;z-index:2}
            .timeline{width:max-content;min-width:100%}.timeline .col-time,.timeline .col-offset,.timeline .col-category,.timeline .col-type,.timeline .col-status,.timeline .col-duration,.timeline .col-details{white-space:nowrap}
            .timeline .col-name{min-width:180px;max-width:320px}.timeline .col-message{min-width:320px;max-width:42vw;overflow-wrap:anywhere}.timeline .col-parent{min-width:180px;max-width:300px;overflow-wrap:anywhere}.timeline .col-details{min-width:130px}
            .details-toggle{appearance:none;padding:5px 9px;border:1px solid var(--border);border-radius:6px;background:var(--panel);color:var(--link);font:inherit;font-weight:600;cursor:pointer}
            .report-enhanced .event-details-row.is-collapsed{display:none}.event-details-row>td{padding:0;background:var(--panel)}
            .event-details-panel{position:sticky;left:0;width:calc(var(--timeline-visible-width,100vw) - 20px);max-width:calc(100vw - 52px);padding:14px 16px;background:var(--panel);border-left:4px solid var(--accent)}
            .event-attributes{min-width:0}.event-list{display:grid;gap:10px}.event-card,.artifact-card{min-width:0;padding:12px;border:1px solid var(--border);border-radius:8px;background:var(--panel);overflow-wrap:anywhere}
            .event-card.failure{border-color:var(--danger-border);background:var(--danger-bg)}.event-card.failure a{color:var(--code-link)}.event-title{display:flex;align-items:flex-start;justify-content:space-between;gap:8px}
            .artifact-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:10px}
            .failure-box{min-width:0;margin-top:10px;padding:12px;border-left:4px solid var(--danger);border-radius:6px;background:var(--code-bg);color:var(--code-text)}.failure-box .muted{color:var(--code-muted)}
            .failure-box .details summary,.failure-box details>summary,.failure-box a{color:var(--code-link)}.failure-box pre{border-color:var(--code-border)}
            .ok-line{margin:0;padding:10px 12px;border:1px solid var(--success-border);background:var(--success-bg);border-radius:8px;color:var(--success-text)}
            .kv{min-width:0;margin:0;display:grid;grid-template-columns:minmax(8rem,min(28%,18rem)) minmax(0,1fr);gap:6px 14px}.kv.compact{margin-top:8px}.kv dt{min-width:0;font-weight:700;overflow-wrap:anywhere}.kv dd{min-width:0;margin:0;overflow-wrap:anywhere;word-break:normal}
            .details summary{cursor:pointer;color:var(--heading);font-weight:600}.tl-tech-body pre,.tl-legacy pre,.failure-box pre{max-width:100%;white-space:pre;overflow:auto;background:var(--code-bg);color:var(--code-text);padding:12px;border-radius:8px;border:1px solid var(--border);font-size:12px}
            .artifact-warning{display:inline-flex;margin-left:6px;padding:1px 6px;border-radius:999px;background:var(--warning-bg);color:var(--warning-text);font-size:12px;font-weight:700}
            .artifact-thumb{display:block;max-width:100%;max-height:180px;margin-top:10px;border:1px solid var(--border);border-radius:8px;object-fit:contain;background:var(--code-bg)}
            .flaky-info,.flaky-warning,.flaky-failure{padding:12px;border:1px solid var(--border);border-radius:8px}.flaky-info{background:var(--info-bg-legacy);color:var(--info-text)}
            .flaky-warning{background:var(--warning-bg);border-color:var(--warning-border);color:var(--warning-text)}.flaky-failure{background:var(--danger-bg);border-color:var(--danger-border);color:var(--danger-text)}
            .locator-observation{margin:0 0 8px}.locator-observation p{margin:4px 0}
            .timeline-scroll-proxy{position:fixed;right:auto;bottom:0;height:22px;overflow-x:auto;overflow-y:hidden;border:1px solid var(--border);border-radius:7px 7px 0 0;background:var(--panel);box-shadow:0 -4px 14px rgba(15,23,42,.16);z-index:30}
            .timeline-scroll-proxy[hidden]{display:none}.timeline-scroll-proxy-content{height:1px}.has-scroll-proxy{padding-bottom:24px}
            .details-toggle:focus-visible,a:focus-visible,summary:focus-visible,.timeline-scroll-proxy:focus-visible{outline:2px solid var(--focus);outline-offset:2px}
            """;

    private static final String RESPONSIVE = """
            @media (max-width:980px){.tl-grid{grid-template-columns:minmax(0,1fr);grid-template-rows:none}.tl-grid>*{grid-column:1!important;grid-row:auto!important}.tl-why{grid-template-columns:minmax(0,1fr)}.tl-why-side{border-left:0;border-top:1px solid var(--border)}.tl-two{grid-template-columns:minmax(0,1fr)}}
            @media (max-width:640px){.tl-topbar-inner{flex-wrap:wrap;padding:12px 14px;gap:10px}.tl-actions{width:100%;justify-content:flex-start}.tl-main{padding:20px 12px 40px}
            .tl-header h1{font-size:22px}.tl-sentence{font-size:17px}.tl-why-main{padding:18px 16px}.tl-why-side{padding:16px}.tl-facts{grid-template-columns:minmax(0,1fr);gap:2px}.tl-facts dd{margin-bottom:10px}
            .tl-steps-head,.tl-section-head{padding:16px 14px 10px}.tl-steps-scroll,.tl-table-scroll{padding:0 14px 12px}.tl-panel-body{padding:16px}.tl-gallery-grid{padding:0 14px 14px;grid-template-columns:repeat(auto-fill,minmax(150px,1fr))}
            .tl-list>li{padding:12px 14px}.tl-tech>summary{padding:16px 14px}.tl-tech-body{padding:0 12px 14px}.kv{grid-template-columns:minmax(0,1fr);gap:2px}.kv dd{margin:0 0 8px}.event-title{display:block}
            .tl-slow{grid-template-columns:minmax(0,1fr) 60px}.tl-slow .tl-track{grid-column:1 / -1;grid-row:2}.event-details-panel{max-width:calc(100vw - 40px)}
            .tl-steps{min-width:0}.tl-steps th,.tl-steps td{padding-left:5px;padding-right:5px}.tl-steps td{font-size:12.5px}.tl-steps .c-name{width:auto}.tl-steps .c-status{width:78px}.tl-steps .c-time{width:58px}.tl-steps .c-bar{width:22%;padding-left:8px}.tl-axis span:nth-child(3){display:none}.tl-row-thumb{display:none}.tl-table{min-width:0}.tl-table th:nth-child(n+4),.tl-table td:nth-child(n+4){display:none}.tl-table td:first-child{overflow-wrap:anywhere}}
            @media (max-width:480px){.tl-steps .c-bar{display:none}}
            @media print{body{background:#fff;color:#111}.tl-actions,.tl-chips,.tl-seg,.tl-js-only,.details-toggle,.tl-sort::after{display:none!important}
            .tl-panel,.session-detail{box-shadow:none;break-inside:avoid}.tl-steps-scroll,.tl-table-scroll,.table-wrap{overflow:visible;max-height:none}.table-wrap th{position:static}
            .report-enhanced .tl-row.is-hidden,.report-enhanced .tl-row.is-filtered{display:table-row}.tl-shot[hidden]{display:block!important}.report-enhanced .event-details-row.is-collapsed{display:table-row}
            details::details-content{content-visibility:visible;display:block}.timeline-scroll-proxy{display:none!important}.has-scroll-proxy{padding-bottom:0}}
            """;
}
