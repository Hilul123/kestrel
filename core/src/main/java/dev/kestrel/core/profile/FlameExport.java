package dev.kestrel.core.profile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a listener {@link CallTree} (frames in groups of three: event, mod, listener) into
 * files: an interactive flamegraph page, folded stacks (speedscope.app, flamegraph.pl) and a
 * plain-text summary. Times are shown in ms per second of measured time, so 1000 = the whole thread.
 */
public final class FlameExport {
    private FlameExport() {}

    /** One listener (event + mod + listener), summed over every place it ran in the tree. */
    public record Listener(String event, String mod, String listener, long selfNanos, long totalNanos, long calls) {}

    public static List<Listener> listeners(CallTree tree) {
        Map<String, long[]> sums = new HashMap<>();
        Map<String, String[]> names = new HashMap<>();
        for (CallTree.Node n : tree.nodes()) {
            int d = n.depth();
            if (d < 3 || d % 3 != 0) continue;
            String mod = n.parent().name(), event = n.parent().parent().name();
            String key = event + '\0' + mod + '\0' + n.name();
            long[] s = sums.computeIfAbsent(key, k -> new long[3]);
            s[0] += n.selfNanos();
            if (!hasSameAncestor(n, event, mod)) s[1] += n.totalNanos(); // don't count recursion twice
            s[2] += n.calls();
            names.putIfAbsent(key, new String[]{event, mod, n.name()});
        }
        List<Listener> out = new ArrayList<>();
        sums.forEach((k, s) -> {
            String[] nm = names.get(k);
            out.add(new Listener(nm[0], nm[1], nm[2], s[0], s[1], s[2]));
        });
        out.sort(Comparator.comparingLong(Listener::selfNanos).reversed());
        return out;
    }

    private static boolean hasSameAncestor(CallTree.Node n, String event, String mod) {
        for (CallTree.Node p = n.parent().parent().parent(); p != null && p.parent() != null; p = p.parent())
            if (p.depth() % 3 == 0 && p.depth() >= 3 && p.name().equals(n.name())
                    && p.parent().name().equals(mod) && p.parent().parent().name().equals(event)) return true;
        return false;
    }

    /** Own time per mod, summed over all its listeners. */
    public static List<Map.Entry<String, Long>> modsBySelf(CallTree tree) {
        Map<String, Long> byMod = new HashMap<>();
        for (Listener l : listeners(tree)) byMod.merge(l.mod(), l.selfNanos(), Long::sum);
        List<Map.Entry<String, Long>> out = new ArrayList<>(byMod.entrySet());
        out.sort(Map.Entry.<String, Long>comparingByValue().reversed());
        return out;
    }

    /** Folded stacks, one line per tree node with own time: {@code a;b;c <microseconds>}. */
    public static List<String> folded(CallTree tree) {
        List<String> out = new ArrayList<>();
        for (CallTree.Node n : tree.nodes()) {
            long us = n.selfNanos() / 1000;
            if (us <= 0 || n.parent() == null) continue;
            StringBuilder sb = new StringBuilder(clean(tree.root().name()));
            for (String p : n.path()) sb.append(';').append(clean(p));
            out.add(sb.append(' ').append(us).toString());
        }
        return out;
    }

    private static String clean(String s) {
        return s.replace(';', ',').replace('\n', ' ').replace(' ', '_');
    }

    /** Plain text: totals, top mods and top listeners by own time. */
    public static List<String> summary(String title, CallTree tree, double seconds, int limit) {
        double s = Math.max(1e-3, seconds);
        List<String> out = new ArrayList<>();
        out.add(title);
        out.add(String.format(Locale.ROOT, "%.0f s measured; event listeners took %.1f ms/s of the thread (1000 = all of it), %.0f listener calls/s",
                seconds, tree.root().totalNanos() / 1e6 / s, tree.root().calls() / s));
        out.add("");
        out.add("Mods by own time (ms/s):");
        int i = 0;
        for (var e : modsBySelf(tree)) {
            if (i++ >= limit) break;
            out.add(String.format(Locale.ROOT, "%3d. %-30s %8.2f", i, e.getKey(), e.getValue() / 1e6 / s));
        }
        out.add("");
        out.add("Listeners by own time (ms/s, calls/s, us per call): mod | event | listener");
        i = 0;
        for (Listener l : listeners(tree)) {
            if (i++ >= limit) break;
            out.add(String.format(Locale.ROOT, "%3d. %8.2f %9.1f %8.1f  %s | %s | %s", i, l.selfNanos() / 1e6 / s, l.calls() / s,
                    l.calls() == 0 ? 0 : l.totalNanos() / 1e3 / l.calls(), l.mod(), l.event(), l.listener()));
        }
        return out;
    }

    /** The tree as compact JSON: {"n":name,"t":totalNs,"c":calls,"k":[children]}. */
    public static String json(CallTree tree) {
        StringBuilder sb = new StringBuilder();
        json(tree.root(), sb);
        return sb.toString();
    }

    private static void json(CallTree.Node n, StringBuilder sb) {
        sb.append("{\"n\":");
        str(n.name(), sb);
        sb.append(",\"t\":").append(n.totalNanos()).append(",\"c\":").append(n.calls());
        List<CallTree.Node> kids = n.children();
        if (!kids.isEmpty()) {
            kids.sort(Comparator.comparingLong(CallTree.Node::totalNanos).reversed());
            sb.append(",\"k\":[");
            for (int i = 0; i < kids.size(); i++) {
                if (i > 0) sb.append(',');
                json(kids.get(i), sb);
            }
            sb.append(']');
        }
        sb.append('}');
    }

    static void str(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '<' -> sb.append("\\u003c"); // never closes the <script> it's embedded in
                case '>' -> sb.append("\\u003e");
                case '&' -> sb.append("\\u0026");
                default -> {
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    /** A self-contained page (no internet needed): zoomable flamegraph, search, sortable listener table. */
    public static String html(String title, String subtitle, CallTree tree, double seconds) {
        StringBuilder data = new StringBuilder();
        str(title, data.append("const TITLE="));
        str(subtitle, data.append(";const SUB="));
        data.append(";const SECONDS=").append(String.format(Locale.ROOT, "%.3f", Math.max(1e-3, seconds)));
        data.append(";const TREE=").append(json(tree)).append(';');
        return PAGE.replace("/*DATA*/", data.toString());
    }

    private static final String PAGE = """
            <!DOCTYPE html>
            <html lang="en"><head><meta charset="utf-8"><title>Kestrel listener profile</title>
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
            :root{--bg:#16181d;--panel:#1f2229;--fg:#e6e6e6;--dim:#9aa0aa;--line:#2e323b;--accent:#ffb84d}
            *{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:14px/1.4 system-ui,-apple-system,"Segoe UI",sans-serif}
            header{padding:16px 20px 8px}h1{margin:0;font-size:20px}.sub{color:var(--dim);margin-top:4px}
            .bar{display:flex;gap:8px;align-items:center;padding:8px 20px;flex-wrap:wrap}
            input{background:var(--panel);color:var(--fg);border:1px solid var(--line);border-radius:6px;padding:6px 10px;min-width:260px;font:inherit}
            button{background:var(--panel);color:var(--fg);border:1px solid var(--line);border-radius:6px;padding:6px 12px;cursor:pointer;font:inherit}
            button:hover{border-color:var(--accent)}.crumbs{color:var(--dim);font-size:13px}.crumbs a{color:var(--accent);cursor:pointer}
            #flame{position:relative;margin:4px 20px;border:1px solid var(--line);border-radius:6px;background:var(--panel);overflow:hidden}
            .f{position:absolute;height:19px;border-radius:2px;font-size:12px;line-height:19px;padding:0 4px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;color:#111;cursor:pointer;border-right:1px solid var(--panel)}
            .f.dim{opacity:.25}.f.hit{outline:2px solid #fff;outline-offset:-2px}
            #tip{position:fixed;pointer-events:none;background:#000d;border:1px solid var(--line);border-radius:6px;padding:8px 10px;font-size:12px;display:none;max-width:520px;z-index:9}
            #tip b{color:var(--accent)}.legend{color:var(--dim);font-size:12px;padding:2px 20px}
            table{border-collapse:collapse;margin:12px 20px 40px;width:calc(100% - 40px);font-size:13px}
            th,td{padding:5px 8px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top}
            th{cursor:pointer;color:var(--dim);font-weight:600;position:sticky;top:0;background:var(--bg)}th:hover{color:var(--fg)}
            td.n{text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}td.l{word-break:break-all;color:#cfd3da}
            .sw{display:inline-block;width:10px;height:10px;border-radius:2px;margin-right:6px;vertical-align:middle}
            h2{font-size:16px;margin:20px 20px 0}
            </style></head><body>
            <header><h1 id="title"></h1><div class="sub" id="sub"></div></header>
            <div class="bar"><input id="q" placeholder="Search mod, event or listener" autocomplete="off">
            <button id="reset">Reset zoom</button><span class="crumbs" id="crumbs"></span></div>
            <div class="legend">Width = time. Each call: event, then the mod, then its listener; nested rows are events fired from inside a listener. Click to zoom, hover for numbers.</div>
            <div id="flame"></div>
            <h2>Listeners by own time</h2>
            <table><thead><tr><th data-k="mod">Mod</th><th data-k="event">Event</th><th data-k="listener">Listener</th>
            <th data-k="self">Own ms/s</th><th data-k="total">Total ms/s</th><th data-k="calls">Calls/s</th><th data-k="per">µs per call</th></tr></thead><tbody id="rows"></tbody></table>
            <div id="tip"></div>
            <script>
            /*DATA*/
            const $=id=>document.getElementById(id);
            $('title').textContent=TITLE;$('sub').textContent=SUB;
            const ms=ns=>ns/1e6/SECONDS;
            const fmt=(v,d=2)=>v.toLocaleString('en-US',{minimumFractionDigits:d,maximumFractionDigits:d});
            function link(n,p,d){n.p=p;n.d=d;let s=n.t;(n.k||[]).forEach(c=>{link(c,n,d+1);s-=c.t});n.s=Math.max(0,s);
              n.kind=d===0?'root':['event','mod','listener'][(d-1)%3];
              n.mod=n.kind==='mod'?n.n:n.kind==='listener'?n.p.n:(p&&p.mod)||'';}
            link(TREE,null,0);
            function hue(s){let h=0;for(const c of s)h=(h*31+c.charCodeAt(0))>>>0;return h%360}
            function color(n){if(n.kind==='root')return'#8a8f99';if(n.kind==='event')return'hsl(210,18%,62%)';
              const h=hue(n.mod);return n.kind==='mod'?`hsl(${h},62%,58%)`:`hsl(${h},70%,70%)`}
            let focus=TREE,query='';
            const flame=$('flame'),tip=$('tip'),ROW=21;
            function matches(n){if(!query)return false;const q=query;return n.n.toLowerCase().includes(q)||(n.mod||'').toLowerCase().includes(q)}
            function draw(){flame.innerHTML='';const W=flame.clientWidth;let maxD=0;const frag=document.createDocumentFragment();
              const anc=[];for(let a=focus.p;a;a=a.p)anc.unshift(a);
              anc.forEach((a,i)=>place(a,0,W,i,true));
              const base=anc.length;
              (function walk(n,x,w,d){if(w<0.6)return;place(n,x,w,d,false);maxD=Math.max(maxD,d);let cx=x;
                (n.k||[]).forEach(c=>{const cw=focus.t?w*c.t/n.t:0;walk(c,cx,cw,d+1);cx+=cw})})(focus,0,W,base);
              function place(n,x,w,d,isAnc){const e=document.createElement('div');e.className='f';
                e.style.left=x+'px';e.style.width=Math.max(1,w-1)+'px';e.style.top=(d*ROW+2)+'px';e.style.background=color(n);
                if(isAnc)e.style.opacity=.55;if(query){if(matches(n))e.classList.add('hit');else e.classList.add('dim')}
                if(w>30)e.textContent=n.n;e.onclick=()=>{focus=n;draw()};
                e.onmousemove=ev=>showTip(ev,n);e.onmouseleave=()=>tip.style.display='none';frag.appendChild(e)}
              flame.style.height=((maxD+1)*ROW+6)+'px';flame.appendChild(frag);crumbs()}
            function showTip(ev,n){const pct=TREE.t?100*n.t/TREE.t:0;
              tip.innerHTML=`<b>${esc(n.n)}</b><br>${n.kind}${n.mod&&n.kind!=='mod'?' · '+esc(n.mod):''}<br>`+
                `total ${fmt(ms(n.t))} ms/s · own ${fmt(ms(n.s))} ms/s<br>${fmt(n.c/SECONDS,1)} calls/s · ${fmt(n.c?n.t/1e3/n.c:0,1)} µs per call<br>${fmt(pct,1)}% of measured listener time`;
              tip.style.display='block';const x=Math.min(ev.clientX+14,innerWidth-tip.offsetWidth-8);tip.style.left=x+'px';tip.style.top=(ev.clientY+14)+'px'}
            function esc(s){return s.replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]))}
            function crumbs(){const c=$('crumbs');c.innerHTML='';const path=[];for(let n=focus;n;n=n.p)path.unshift(n);
              path.forEach((n,i)=>{const a=document.createElement('a');a.textContent=n.n;a.onclick=()=>{focus=n;draw()};c.appendChild(a);if(i<path.length-1)c.append(' › ')})}
            // listener table: same listener summed over every place it ran
            const agg=new Map();
            (function walk(n){if(n.kind==='listener'){const key=n.p.p.n+'\\0'+n.mod+'\\0'+n.n;let r=agg.get(key);
              if(!r)agg.set(key,r={event:n.p.p.n,mod:n.mod,listener:n.n,self:0,total:0,calls:0});r.self+=n.s;r.total+=n.t;r.calls+=n.c}
              (n.k||[]).forEach(walk)})(TREE);
            const rows=[...agg.values()].map(r=>({...r,self:ms(r.self),per:r.calls?r.total/1e3/r.calls:0,total:ms(r.total),calls:r.calls/SECONDS}));
            let sortK='self',sortDir=-1;
            function table(){const q=query;const list=rows.filter(r=>!q||(r.mod+' '+r.event+' '+r.listener).toLowerCase().includes(q))
              .sort((a,b)=>{const x=a[sortK],y=b[sortK];return(typeof x==='string'?x.localeCompare(y):x-y)*sortDir});
              $('rows').innerHTML=list.slice(0,500).map(r=>`<tr><td><span class="sw" style="background:hsl(${hue(r.mod)},62%,58%)"></span>${esc(r.mod)}</td><td>${esc(r.event)}</td><td class="l">${esc(r.listener)}</td>`+
                `<td class="n">${fmt(r.self)}</td><td class="n">${fmt(r.total)}</td><td class="n">${fmt(r.calls,1)}</td><td class="n">${fmt(r.per,1)}</td></tr>`).join('')}
            document.querySelectorAll('th').forEach(th=>th.onclick=()=>{const k=th.dataset.k;sortDir=k===sortK?-sortDir:(['mod','event','listener'].includes(k)?1:-1);sortK=k;table()});
            $('q').oninput=e=>{query=e.target.value.trim().toLowerCase();draw();table()};
            $('reset').onclick=()=>{focus=TREE;draw()};
            addEventListener('resize',draw);draw();table();
            </script></body></html>
            """;
}
