package com.nuvio.app.features.games

/** The page on the phones. Names and questions are only ever set as text, never as markup. */
internal object QuizPage {
    val html: String = """<!doctype html>
<html lang="de"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, user-scalable=no">
<meta name="theme-color" content="#0b0b0d"><title>Archi’s Quiz Time</title>
<style>
:root{color-scheme:dark}*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{height:100%}body{margin:0;background:radial-gradient(120% 60% at 50% -10%,#4a3712 0,#1b1509 45%,#0b0a08 100%) fixed;color:#f5f5f7;font-family:system-ui,-apple-system,"Segoe UI",sans-serif;display:flex;flex-direction:column;
padding:max(16px,env(safe-area-inset-top)) 16px max(16px,env(safe-area-inset-bottom))}
header{display:flex;justify-content:space-between;align-items:center;font-weight:700;font-size:15px;min-height:28px}
header span:last-child{color:#a0a0a8;font-variant-numeric:tabular-nums}
#bar{height:6px;border-radius:9px;background:#26262a;overflow:hidden;margin:12px 0 4px;visibility:hidden}#bar i{display:block;height:100%;width:100%;background:#ffc857;border-radius:9px}#bar.hot i{background:#ff5d5d}
main{flex:1;display:flex;flex-direction:column;justify-content:center;gap:14px;text-align:center}
h1{font-size:27px;margin:0;line-height:1.2;text-wrap:balance}h2{font-size:21px;margin:8px 0;line-height:1.3;text-wrap:balance;overflow-wrap:anywhere}p{color:#a0a0a8;margin:0;font-size:16px;line-height:1.45}
input{font:inherit;font-size:20px;padding:16px;border-radius:14px;border:1px solid #3a3a40;background:#17171a;color:#fff;text-align:center;width:100%}
button{font:inherit;font-weight:700;border:0;border-radius:16px;color:#fff;padding:14px;cursor:pointer}
#go{background:linear-gradient(#ffd77d,#f0ab2e);color:#241a05;box-shadow:0 6px 24px #f0ab2e55;font-size:19px;padding:17px}
.link{background:none;color:#ffc857;font-size:16px}
.g{flex:1;display:grid;grid-template-columns:1fr 1fr;gap:12px;max-height:430px}
.g button{font-size:18px;min-height:110px;overflow-wrap:anywhere;transition:opacity .2s,transform .1s}.g button:active{transform:scale(.97)}
.c0{background:#2f6fd6}.c1{background:#c98a12}.c2{background:#219a63}.c3{background:#cf3f4c}.dim{opacity:.22}.pick{outline:4px solid #fff}
.big{font-size:72px;font-weight:800;line-height:1.1}.pop{animation:pop .5s cubic-bezier(.2,1.6,.4,1) both}.gold{color:#ffc857}.g button{box-shadow:inset 0 -5px 0 #0003;animation:pop .4s both}.g button:nth-child(2){animation-delay:.07s}.g button:nth-child(3){animation-delay:.14s}.g button:nth-child(4){animation-delay:.21s}
@keyframes pop{from{transform:scale(.6);opacity:0}}.dim{animation:none!important}.pick{animation:none!important}
@media (prefers-reduced-motion:reduce){*{animation:none!important}}
</style></head><body>
<header><span id="who">Archi’s Quiz Time</span><span id="pts"></span></header><div id="bar"><i></i></div><main id="m"></main>
<script>
const base=location.pathname.replace(/\/+${"$"}/,''),m=document.getElementById('m'),who=document.getElementById('who'),pts=document.getElementById('pts'),bar=document.getElementById('bar');
let id='',name='',avatar='',editing=false,asked=false,shown='',endAt=0,total=1,picked=-1,fails=0,hot=false;
// This phone's own lasting id, name and animal: it takes its place again by itself, also another day.
const load=k=>{try{return localStorage.getItem('quiz-'+k)||''}catch(e){return ''}},save=(k,v)=>{try{localStorage.setItem('quiz-'+k,v)}catch(e){}};
id=load('id');name=load('name');avatar=load('avatar');
if(!/^[a-z0-9]{16,40}${"$"}/.test(id)){id=[...crypto.getRandomValues(new Uint8Array(24))].map(b=>(b%36).toString(36)).join('');save('id',id)}
const enter=n=>post('join',{name:n,key:id,avatar}).then(r=>{if(!r.id)return false;name=n;save('name',n);return true});
const el=(t,x,c)=>{const e=document.createElement(t);if(x!=null)e.textContent=x;if(c)e.className=c;return e};
const show=(...n)=>m.replaceChildren(...n);
const post=(p,d)=>fetch(base+'/'+p,{method:'POST',body:new URLSearchParams(d)}).then(r=>r.json());
function join(){
 const back=editing;
 const i=el('input');i.maxLength=14;i.value=name;i.placeholder='Dein Name';i.autocomplete='off';
 const b=el('button','Mitspielen');b.id='go';
 const say=el('p','Gib deinen Namen ein und schau dann auf den großen Bildschirm.');
 b.onclick=async()=>{if(!i.value.trim())return i.focus();b.disabled=true;
  try{if(await enter(i.value.trim())){editing=false;shown='';tick()}else say.textContent='Die Runde ist leider voll.'}
  catch(e){say.textContent='Keine Verbindung. Bist du im selben WLAN?'}b.disabled=false};
 i.onkeydown=e=>{if(e.key==='Enter')b.click()};
 show(el('div','🎤','big pop'),el('h1','Archi’s Quiz Time','gold'),say,i,b);
 if(back){const c=el('button','Abbrechen','link');c.onclick=()=>{editing=false;shown='';tick()};m.append(c)}}
function ask(s){
 const g=el('div',null,'g');picked=s.choice;
 s.choices.forEach((t,n)=>{const b=el('button',t,'c'+n);if(picked>=0)b.classList.add(picked===n?'pick':'dim');
  b.onclick=()=>{if(picked>=0)return;picked=n;[...g.children].forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));if(navigator.vibrate)navigator.vibrate(20);
   post('answer',{id,round:s.round,choice:n}).catch(()=>{})};g.append(b)});
 show(el('h2',s.question),g)}
function draw(s){
 if(editing)return;
 if(!s.known){
  // Known from before: straight in again, unless the host took this phone out.
  if(name&&!asked&&!s.removed){asked=true;enter(name).then(()=>{shown='';tick()}).catch(()=>{asked=false});return}
  if(shown!=='join'){shown='join';who.textContent='Archi’s Quiz Time';pts.textContent='';bar.style.visibility='hidden';join()}return}
 asked=false;if(s.avatar!==avatar){avatar=s.avatar;save('avatar',avatar)}
 who.textContent=s.avatar+' '+s.name+(s.teams?(s.team?' · Team Weiß':' · Team Gold'):'');pts.textContent=s.phase==='LOBBY'?'':s.score+' Punkte';
 endAt=performance.now()+s.left;total=s.total;hot=s.phase==='QUESTION';bar.style.visibility=s.phase==='QUESTION'?'visible':'hidden';
 const key=s.phase+s.round;if(key===shown)return;shown=key;
 if(s.phase==='LOBBY'){const c=el('button','Name ändern','link');c.onclick=()=>{editing=true;join()};show(el('div',s.avatar,'big pop'),el('h1','Du bist dabei, '+s.name+'!'),el('p','Gleich geht es los. Schau auf den großen Bildschirm.'),c)}
 else if(s.phase==='READY')show(el('p','Frage '+(s.round+1)+' von '+s.rounds),el('h1',s.category,'gold pop'),el('p',s.double?'Letzte Frage: Sie zählt doppelt!':'Mach dich bereit …'));
 else if(s.phase==='QUESTION')ask(s);
 else if(s.phase==='REVEAL'){const ok=s.choice===s.right;if(navigator.vibrate)navigator.vibrate(ok?[40,60,40]:120);show(el('div',ok?'🎉':(s.choice<0?'⏰':'😬'),'big pop'),el('h1',ok?'Richtig! +'+s.gained:(s.choice<0?'Zu langsam':'Leider falsch')),
  ok&&s.streak>1?el('p','🔥 '+s.streak+' richtige in Folge!','gold'):'',el('p',ok?'Du bist auf Platz '+s.rank+'.':'Richtig war: '+s.choices[s.right]),el('p','Frage '+(s.round+1)+' von '+s.rounds))}
 else show(el('div',s.rank===1?'🏆':s.rank===2?'🥈':s.rank===3?'🥉':s.avatar,'big pop'),el('h1',s.rank===1?'Du hast gewonnen!':'Platz '+s.rank+' von '+s.players),el('p',s.score+' Punkte. Vielleicht gibt es noch eine Runde.'))}
async function tick(){
 try{const r=await fetch(base+'/state?id='+encodeURIComponent(id),{cache:'no-store'});if(!r.ok)throw 0;draw(await r.json());fails=0}
 catch(e){if(++fails===6){shown='off';bar.style.visibility='hidden';show(el('h1','Verbindung weg'),el('p','Ist das Quiz noch offen und dein Handy im selben WLAN? Es geht von selbst weiter, dein Platz bleibt. Klappt es nicht, scann den Code noch einmal.'))}}}
setInterval(tick,600);tick();document.addEventListener('visibilitychange',()=>{if(!document.hidden)tick()});
(function f(){bar.classList.toggle('hot',hot&&endAt-performance.now()<5000);bar.firstChild.style.width=Math.max(0,Math.min(100,(endAt-performance.now())/total*100))+'%';requestAnimationFrame(f)})();
</script></body></html>"""
}
