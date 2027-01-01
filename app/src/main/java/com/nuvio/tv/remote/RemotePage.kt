package com.nuvio.tv.remote

/**
 * The remote control on the phone: keys or a touchpad, and a text field that writes along on the big
 * screen. Opened by scanning a code once; nothing has to be installed.
 */
internal object RemotePage {
    fun of(words: Map<String, String>, pointer: Boolean, setUp: Boolean = false): String {
        fun t(key: String) = words.getValue(key).replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        val keys = """<div class="pad"><button data-k="up" class="up">▲</button><button data-k="left" class="le">◀</button><button data-k="ok" class="ok">OK</button><button data-k="right" class="ri">▶</button><button data-k="down" class="do">▼</button></div>"""
        val touch = """<div id="touch"><span>${t("touch")}</span></div>"""
        val tabs = if (!setUp) "" else """<nav><button id="n0" class="on">🎮 ${t("remote")}</button><button id="n1">⚙️ ${t("set")}</button></nav>"""
        val setup = if (!setUp) "" else """<section id="p1" hidden><p id="say" class="say" hidden></p>
<button class="card" data-w="setup"><b>🔗 ${t("add")}</b><small>${t("addText")}</small></button>
<button class="card" data-w="home"><b>🏠 ${t("order")}</b><small>${t("orderText")}</small></button>
<div id="notes"></div>
<details><summary>${t("help")}</summary><p>${t("help1")}</p><p>${t("help2")}</p><p>${t("help3")}</p></details></section>
<script>
const p0=document.getElementById('p0'),p1=document.getElementById('p1'),say=document.getElementById('say');let want='',late;
function tab(n){p0.hidden=n===1;p1.hidden=n===0;document.getElementById('n0').className=n?'':'on';document.getElementById('n1').className=n?'on':'';document.body.style.touchAction=n?'auto':'none'}
document.getElementById('n0').onclick=()=>tab(0);document.getElementById('n1').onclick=()=>tab(1);if(location.hash==='#s')tab(1);
const tell=(x,bad)=>{say.hidden=!x;say.textContent=x;say.className='say'+(bad?' bad':'')};
document.querySelectorAll('[data-w]').forEach(b=>b.onclick=()=>{want=b.dataset.w;tell("${t("wait")}");clearTimeout(late);late=setTimeout(()=>{if(want){want='';tell("${t("late")}",true)}},15000);post('open',{w:want}).catch(()=>tell("${t("late")}",true));go(last)});
let last={};function go(s){last=s;if(want&&s.pages&&s.pages[want]){const u=s.pages[want];want='';clearTimeout(late);tell('');location.href=u}
 const box=document.getElementById('notes');box.replaceChildren();if(s.notes&&s.notes.length){const h=document.createElement('h3');h.textContent="${t("done")}";box.append(h);s.notes.forEach(([ok,x])=>{const d=document.createElement('p');d.className=ok?'yes':'no';d.textContent=(ok?'✅ ':'⚠️ ')+x;box.append(d)})}}
window.addEventListener('pageshow',e=>{if(e.persisted){want='';tell('');tab(1);tick()}});
</script>"""
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover,user-scalable=no">
<meta name="theme-color" content="#0b0b0d"><title>4RCHI0S</title><style>
:root{color-scheme:dark}*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}html,body{height:100%;margin:0;background:#0b0b0d;color:#f5f5f7;font:600 17px system-ui,sans-serif;overscroll-behavior:none}
body{display:flex;flex-direction:column;gap:14px;padding:max(14px,env(safe-area-inset-top)) 16px max(18px,env(safe-area-inset-bottom));max-width:520px;margin:auto;user-select:none;-webkit-user-select:none;touch-action:none}
header{display:flex;justify-content:space-between;align-items:center;font-weight:600;letter-spacing:.5px}header small{color:#8d8d95;font-weight:500}header small.off{color:#ff6b6b}
button{font:inherit;color:#f5f5f7;background:#1b1b1f;border:1px solid #ffffff12;border-radius:18px;padding:16px 10px}button:active{background:#34343b;transform:scale(.97)}
.row{display:grid;grid-auto-flow:column;grid-auto-columns:1fr;gap:10px}.pad{flex:1;display:grid;grid-template:repeat(3,1fr)/repeat(3,1fr);gap:10px;min-height:205px;max-height:400px}
.pad button{font-size:26px;border-radius:26px}.up{grid-area:1/2}.le{grid-area:2/1}.ok{grid-area:2/2;background:#f5f5f7;color:#0b0b0d;font-weight:650}.ok:active{background:#c9c9cf}.ri{grid-area:2/3}.do{grid-area:3/2}
#touch{flex:1;min-height:270px;background:#141417;border:1px solid #ffffff12;border-radius:26px;display:flex;align-items:center;justify-content:center;text-align:center;color:#6f6f78;padding:30px;touch-action:none}
#box{display:flex;gap:10px}#box input{flex:1;min-width:0;font:inherit;font-size:18px;color:#fff;background:#17171a;border:1px solid #3a3a40;border-radius:16px;padding:15px;user-select:text;-webkit-user-select:text;outline:0}#box input:focus{border-color:#f5f5f7}
#box.now input{border-color:#f5f5f7;box-shadow:0 0 0 3px #ffffff22}.tip{margin:0;color:#8d8d95;font-size:14px;font-weight:430;text-align:center;min-height:18px}
[hidden]{display:none!important}nav{display:grid;grid-template-columns:1fr 1fr;gap:8px;background:#141417;border-radius:18px;padding:5px}nav button{border:0;background:none;padding:12px 4px;font-size:15px;white-space:nowrap;border-radius:14px;color:#a6a6ae}nav button.on{background:#f5f5f7;color:#0b0b0d}
#p0{flex:1;display:flex;flex-direction:column;gap:14px}#p1{display:flex;flex-direction:column;gap:12px;overflow-y:auto}.card{text-align:left;display:flex;flex-direction:column;gap:6px;padding:20px}.card b{font-size:19px}.card small{color:#a6a6ae;font-size:14px;font-weight:430;line-height:1.4}
.say{margin:0;background:#1b1b1f;border-radius:16px;padding:14px 16px}.say.bad{background:#4a1a1e}#notes h3{margin:8px 4px 4px;font-size:15px;color:#a6a6ae}#notes p{margin:6px 0;background:#141417;border-radius:14px;padding:12px 14px;font-size:15px;font-weight:430}#notes .no{background:#3a1c1e}
details{background:#141417;border-radius:18px;padding:16px}summary{font-weight:550}details p{color:#c9c9cf;font-size:15px;font-weight:430;line-height:1.45}
.game{background:#ffc857;color:#241a05;border:0}
</style></head><body><header><span>4RCHI0S</span><small id="st">…</small></header>
<button id="game" class="game" hidden>${t("game")}</button>
$tabs<div id="p0"><div id="box"><input id="tx" placeholder="${t("type")}" autocomplete="off" autocorrect="off" autocapitalize="off" spellcheck="false" enterkeyhint="send"><button data-k="del">⌫</button><button id="eye">👁</button><button data-k="enter">⏎</button></div><p class="tip" id="tip">${t("hint")}</p>
${if (pointer) touch else keys}
<div class="row"><button data-k="back">↩ ${t("back")}</button>${if (pointer) """<button data-k="full">⛶ ${t("home")}</button>""" else """<button data-k="hold">⋯ ${t("menu")}</button>"""}</div>
<div class="row"><button data-k="rewind">⏪</button><button data-k="play">⏯</button><button data-k="forward">⏩</button></div>
<div class="row"><button data-k="quieter">🔉</button><button data-k="louder">🔊</button></div></div>
<script>
// Came over from a game: back to it, but only to this same device.
try{const g=new URL(new URLSearchParams(location.hash.slice(1)).get('g')||'x:');if(g.protocol==='http:'&&g.hostname===location.hostname){const b=document.getElementById('game');b.hidden=false;b.onclick=()=>{location.href=g.origin+g.pathname}}}catch(e){}
const W={on:"${t("on")}",off:"${t("off")}",field:"${t("field")}",hint:"${t("hint")}"},base=location.pathname.replace(/\/+${'$'}/,''),q=id=>document.getElementById(id),tx=q('tx'),st=q('st'),tip=q('tip');
const post=(w,d)=>{const c=new AbortController(),t=setTimeout(()=>c.abort(),3000);return fetch(base+'/'+w,{method:'POST',body:new URLSearchParams(d),signal:c.signal}).finally(()=>clearTimeout(t))};
// One after the other, so nothing overtakes; moves of the pointer are added up while one is on its way.
let wait,dirty=false,shut=0,line=Promise.resolve(),dx=0,dy=0,moving=false;const send=(w,d)=>{line=line.then(()=>post(w,d)).catch(()=>{});return line};
const key=k=>{if(navigator.vibrate)navigator.vibrate(12);if(k==='del'&&tx.value){tx.value=[...tx.value].slice(0,-1).join('');dirty=true;typed=performance.now();return write()}if(k==='enter')flushText();send('key',{k})};
document.querySelectorAll('[data-k]').forEach(b=>{let t,r;const k=b.dataset.k,again=['up','down','left','right','louder','quieter','del'].includes(k);
 const stop=()=>{clearTimeout(t);clearInterval(r)};b.onpointerdown=e=>{e.preventDefault();stop();key(k);if(again)t=setTimeout(()=>{r=setInterval(()=>key(k),130)},420)};b.onpointerup=b.onpointercancel=b.onpointerleave=stop;b.oncontextmenu=()=>false});
const flushText=()=>{clearTimeout(wait);if(dirty){dirty=false;send('text',{t:tx.value})}};
// Only the newest text, one after the other: what was typed meanwhile goes along with the next one.
let sending=false,typed=0;const write=()=>{if(sending||!dirty)return;sending=true;dirty=false;const t=tx.value;line=line.then(()=>post('text',{t})).catch(()=>{dirty=true});line.then(()=>{sending=false;if(dirty){clearTimeout(wait);wait=setTimeout(write,30)}})};
tx.oninput=()=>{dirty=true;typed=performance.now();clearTimeout(wait);wait=setTimeout(write,30)};
tx.onkeydown=e=>{if(e.key==='Enter'){e.preventDefault();flushText();key('enter');tx.blur()}};
q('eye').onclick=()=>{tx.type=tx.type==='password'?'text':'password'};
const pad=q('touch');if(pad){const p=new Map();let moved=0,at=0,two=false;
 const flush=()=>{if(moving||!dx&&!dy)return;moving=true;const a=dx,b=dy;dx=dy=0;post(two?'scroll':'move',{x:a.toFixed(1),y:b.toFixed(1)}).catch(()=>{}).then(()=>{moving=false;flush()})};
 pad.onpointerdown=e=>{pad.setPointerCapture(e.pointerId);p.set(e.pointerId,[e.clientX,e.clientY]);if(p.size===1){moved=0;at=performance.now();two=false}else two=true};
 pad.onpointermove=e=>{const o=p.get(e.pointerId);if(!o)return;const x=e.clientX-o[0],y=e.clientY-o[1];p.set(e.pointerId,[e.clientX,e.clientY]);moved+=Math.abs(x)+Math.abs(y);if(two){dy+=y/2}else{const f=1.4+Math.min(2,Math.hypot(x,y)/9);dx+=x*f;dy+=y*f}flush()};
 pad.onpointerup=pad.onpointercancel=e=>{if(p.delete(e.pointerId)&&!p.size&&moved<9&&performance.now()-at<350)key(two?'right-click':'click')}}
let gone,at,v='',field=false,bad=0;async function tick(){if(document.hidden)return setTimeout(tick,600);try{const c=new AbortController(),t=setTimeout(()=>c.abort(),4000),r=await fetch(base+'/state?v='+encodeURIComponent(v),{signal:c.signal,cache:'no-store'});clearTimeout(t);if(!r.ok)throw 0;const s=await r.json();bad=0;v=s.v;st.textContent=W.on;st.className='';if(window.go)go(s);
 if(s.field!==at){if(at!==undefined&&s.typing&&performance.now()-typed>500){clearTimeout(wait);dirty=false;tx.value=''}at=s.field}
 if(s.typing!==field){field=s.typing;q('box').className=field?'now':'';tip.textContent=field?W.field:W.hint;tx.type=s.secret?'password':'text';clearTimeout(gone);if(field){if(performance.now()-shut>2000&&performance.now()-typed>4000)tx.value='';if(navigator.vibrate)navigator.vibrate([20,40,20]);tx.focus()}else{shut=performance.now();gone=setTimeout(()=>tx.blur(),1500)}}
 setTimeout(tick,60)}catch(e){if(++bad>1){st.textContent=W.off;st.className='off'}setTimeout(tick,900)}}tick();
</script>$setup${com.nuvio.tv.games.ArchiTouch.html}</body></html>"""
    }
}
