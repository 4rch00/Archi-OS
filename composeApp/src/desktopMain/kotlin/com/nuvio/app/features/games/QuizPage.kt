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
.row{display:flex;flex-wrap:wrap;gap:8px}.row button{background:#2a251b;padding:11px 16px;font-size:16px;border-radius:99px}.row button.on{background:#ffc857;color:#241a05}
h3{font-size:17px;margin:10px 0 0;text-align:left}main.top{justify-content:flex-start;padding-top:10px}main.top p{text-align:left}
.man{display:flex;align-items:center;gap:8px;text-align:left;background:#17140ecc;border-radius:14px;padding:8px 12px;font-weight:700}.man span{flex:1;overflow-wrap:anywhere}.man button{background:#2a251b;font-size:14px;padding:9px 11px;border-radius:10px}.man.off{opacity:.5}
.main{background:linear-gradient(#ffd77d,#f0ab2e);color:#241a05;font-size:19px;padding:17px}
.duo{display:flex;justify-content:center;gap:10px}
.tip{color:#f4f4f6;font-weight:600}.say{background:#f7f3e8;color:#241a05;font-weight:700;font-size:19px;border-radius:18px;padding:14px 18px;text-wrap:balance}.rules{background:#ffffff0d;border-radius:16px;padding:12px 16px;text-align:left}.rules h3{margin:0 0 6px}.rules p{margin:6px 0;font-size:15px}
.faces{display:grid;grid-template-columns:repeat(6,1fr);gap:7px}.faces button{background:#2a251b;font-size:25px;padding:9px 0;border-radius:13px}.faces button.on{background:#ffc857}.faces button:disabled{opacity:.2}.bomb{background:#5a1a1a;color:#ffe3e3;border-radius:14px;padding:11px 14px;font-weight:700;font-size:16px}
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
let id='',name='',avatar='',editing=false,asked=false,shown='',endAt=0,total=1,picked=-1,fails=0,hot=false,left=false,pend=null,faces=[];
// This phone's own lasting id, name and animal: it takes its place again by itself, also another day.
const load=k=>{try{return localStorage.getItem('quiz-'+k)||''}catch(e){return ''}},save=(k,v)=>{try{localStorage.setItem('quiz-'+k,v)}catch(e){}};
id=load('id');name=load('name');avatar=load('avatar');
if(!/^[a-z0-9]{16,40}${"$"}/.test(id)){id=[...crypto.getRandomValues(new Uint8Array(24))].map(b=>(b%36).toString(36)).join('');save('id',id)}
const enter=n=>post('join',{name:n,key:id,avatar}).then(r=>{if(!r.id)return false;name=n;save('name',n);return true});
const el=(t,x,c)=>{const e=document.createElement(t);if(x!=null)e.textContent=x;if(c)e.className=c;return e};
const show=(...n)=>{m.className='';m.replaceChildren(...n)};
// No request may hang: after two and a half seconds without an answer the next one goes out.
const ask1=(u,o)=>{const c=new AbortController(),t=setTimeout(()=>c.abort(),2500);return fetch(base+'/'+u,{...o,signal:c.signal,cache:'no-store'}).then(r=>{if(!r.ok)throw 0;return r.json()}).finally(()=>clearTimeout(t))};
const post=(p,d)=>ask1(p,{method:'POST',body:new URLSearchParams(d)});
function picker(){
 const box=el('div',null,'faces'),say=el('p','');const mark=()=>{say.textContent=(faces.find(f=>f[0]===avatar)||[])[1]||'Such dir ein Gesicht aus.';[...box.children].forEach((b,i)=>b.classList.toggle('on',faces[i][0]===avatar))};
 faces.forEach(([f,t,taken])=>{const b=btn(f,()=>{avatar=f;save('avatar',f);mark()});b.disabled=!!taken;b.setAttribute('aria-label',t);box.append(b)});mark();return faces.length?[box,say]:[]}
function join(gone){
 const back=editing,typed=m.querySelector('input')?.value;
 const i=el('input');i.maxLength=14;i.value=typed||name;i.placeholder='Dein Name';i.autocomplete='off';
 const b=el('button','Mitspielen');b.id='go';
 const say=el('p','Gib deinen Namen ein und schau dann auf den großen Bildschirm.');
 b.onclick=async()=>{if(!i.value.trim())return i.focus();b.disabled=true;
  try{if(await enter(i.value.trim())){editing=false;shown='';tick()}else say.textContent='Die Runde ist leider voll.'}
  catch(e){say.textContent='Keine Verbindung. Bist du im selben WLAN?'}b.disabled=false};
 i.onkeydown=e=>{if(e.key==='Enter')b.click()};
 // Someone is missing: one tap takes the place back, with all points, also in another browser.
 const mine=(gone||[]).map(n=>btn('Ich bin '+n,()=>enter(n).then(()=>{shown='';tick()}).catch(()=>{}),'main'));
 show(el('div','🎤','big pop'),el('h1','Archi’s Quiz Time','gold'),...(mine.length?[el('p','Warst du gerade noch dabei?'),...mine,el('p','Oder neu einsteigen:')]:[say]),i,...picker(),b);
 if(back){const c=el('button','Abbrechen','link');c.onclick=()=>{editing=false;shown='';tick()};m.append(c)}}
// Phones that fall asleep would stop the game for everyone: a silent clip keeps the screen on from the first tap.
let clip;const wake=()=>{if(!clip){clip=el('video');clip.setAttribute('playsinline','');clip.loop=true;clip.style.cssText='position:fixed;width:1px;height:1px;opacity:.01;pointer-events:none';
 clip.src='data:video/mp4;base64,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';document.body.append(clip)}if(clip.paused)clip.play().catch(()=>{})};
document.addEventListener('click',wake);
const act=(what,value='')=>{post('control',{id,do:what,value}).then(tick).catch(()=>{})};
const btn=(t,f,c)=>{const b=el('button',t,c);b.onclick=f;return b};
// Ending the round takes a second tap, so nobody does it by accident.
const stop=()=>{const b=btn('Runde beenden',()=>{if(b.sure)return act('finish');b.sure=1;b.textContent='Wirklich beenden?';setTimeout(()=>{b.sure=0;b.textContent='Runde beenden'},3000)},'link');return b};
const quit=()=>{const b=btn('Ich höre auf',()=>{if(b.sure){left=true;return act('leave')}b.sure=1;b.textContent='Wirklich aufhören?';setTimeout(()=>{b.sure=0;b.textContent='Ich höre auf'},3000)},'link');return b};
const hold=()=>btn('Pause',()=>act('pause'),'link');
const duo=(...b)=>{const r=el('div',null,'duo');r.append(...b);return r};
const row=(...b)=>{const r=el('div',null,'row');r.append(...b);return r};
function lead(s){
 const pick=(what,list,now,unit)=>row(...list.map(n=>btn(n+(unit||''),()=>act(what,n),n===now?'on':'')));
 const people=s.people.map(([n,a,t,off,own])=>{const r=el('div',null,'man'+(off?' off':''));r.append(el('span',a+' '+n+(own?' 👑':'')));
  if(s.teams)r.append(btn(t==='1'?'Weiß':'Gold',()=>act('team',n)));if(!own)r.append(btn('👑',()=>act('lead',n)),btn('✕',()=>act('remove',n)));return r});
 const again=m.classList.contains('top'),y=scrollY;
 show(el('h1','Du bist Spielleiter 👑'),el('p','Stell das Spiel hier oder am großen Bildschirm ein. Mit 👑 gibst du die Leitung weiter.'),btn("Los geht's!",()=>act('start'),'main'),rules(s),
  el('h3','Mitspieler'),...people,el('h3','Spielart'),row(btn('Jeder gegen jeden',()=>act('teams','0'),s.teams?'':'on'),btn('Zwei Teams',()=>act('teams','1'),s.teams?'on':'')),
  el('h3','Dauer'),pick('rounds',[5,10,15,20],s.minutes?0:s.roundsSet,' Fragen'),pick('minutes',[10,20,45],s.minutes,' Minuten'),el('p','Nach Minuten gespielt, gibt es eine Bestenliste.'),
  el('h3','Extras'),row(btn('Schätzfragen',()=>act('estimates',s.estimates?'0':'1'),s.estimates?'on':''),btn('💣 Bombe',()=>act('bomb',s.bombs?'0':'1'),s.bombs?'on':'')),
  el('h3','Zeit pro Frage'),pick('seconds',[10,20,30],s.seconds,' s'),
  el('h3','Schwierigkeit'),row(...['Gemischt','Leicht','Mittel','Schwer'].map((n,i)=>btn(n,()=>act('level',i),i===s.level?'on':''))),
  el('h3','Showmaster'),row(...['Brav','Frech','Gnadenlos','Aus'].map((n,i)=>btn(n,()=>act('tone',i),i===s.tone?'on':''))),
  el('h3','Kategorien'),row(btn('Alle',()=>act('category'),s.chosen.length?'':'on'),...s.categories.map(c=>btn(c,()=>act('category',c),s.chosen.includes(c)?'on':''))),
  btn('Name und Gesicht ändern',()=>{editing=true;join()},'link'));m.className='top';if(again)scrollTo(0,y)}
const LOOK='👀 Schau auf den großen Bildschirm!',SENT='✅ Antwort ist drin. Schau auf den großen Bildschirm!';
const holds=s=>s.bomb?el('p','💣 Du hast die Bombe! '+(s.estimate?'Schätz am besten von allen':'Antworte richtig')+', dann wandert sie weiter.','bomb'):s.bombName?el('p','💣 '+s.bombName+' hat die Bombe.'):'';
function guess(s){
 const i=el('input'),tip=el('p',s.choice>=0?SENT:LOOK,'tip'),b=btn('Schätzen',()=>{const n=i.value.replace(/\D/g,'');if(!n||picked>=0)return i.focus();picked=1;pend={round:s.round,number:n};i.disabled=b.disabled=true;tip.textContent=SENT;i.blur();send()},'main');
 picked=s.choice>=0?1:pend&&pend.round===s.round?1:-1;i.inputMode='numeric';i.maxLength=9;i.placeholder='Deine Zahl';i.autocomplete='off';i.onkeydown=e=>{if(e.key==='Enter')b.click()};
 if(picked>=0){i.value=s.guess||pend?.number||'';i.disabled=b.disabled=true;tip.textContent=SENT}
 show(holds(s),tip,i,b,duo(hold(),s.leader?stop():''));if(picked<0)i.focus()}
const rules=s=>{const r=el('div',null,'rules');r.append(el('h3','So geht’s'),...(s.rules||[]).map(t=>el('p',t)));return r};
function ask(s){
 const g=el('div',null,'g'),tip=el('p',s.choice>=0?SENT:LOOK,'tip');picked=s.choice>=0?s.choice:pend&&pend.round===s.round?pend.choice:-1;if(picked>=0)tip.textContent=SENT;
 s.choices.forEach((t,n)=>{const b=el('button',t,'c'+n);if(picked>=0)b.classList.add(picked===n?'pick':'dim');
  b.onclick=()=>{if(picked>=0)return;picked=n;tip.textContent=SENT;[...g.children].forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));if(navigator.vibrate)navigator.vibrate(20);
   pend={round:s.round,choice:n};send()};g.append(b)});
 show(holds(s),tip,g,duo(hold(),s.leader?stop():''))}
// The answer goes out again until the big screen has it: a short hiccup must not cost anyone the points.
const send=()=>{if(pend)post('number' in pend?'guess':'answer',{id,...pend}).catch(()=>{})};
function draw(s){
 if(s.faces)faces=s.faces;if(s.known&&!name)name=s.name;
 // The round started while somebody was still changing the name.
 if(s.known&&s.phase!=='LOBBY'&&s.phase!=='END')editing=false;
 if(editing)return;
 if(!s.known){
  // Known from before: straight in again, unless the host took this phone out.
  if(name&&!asked&&!s.removed){asked=true;enter(name).then(()=>{shown='';tick()}).catch(()=>{asked=false});return}
  const gone=s.paused?s.missing:[],k='join'+gone;
  if(shown!==k){shown=k;who.textContent='Archi’s Quiz Time';pts.textContent='';bar.style.visibility='hidden';join(gone)}return}
 if(s.phase==='LOBBY'||s.phase==='END')pend=null;
 if(s.phase==='QUESTION'&&!s.paused&&s.choice<0&&pend&&pend.round===s.round)send();
 asked=false;if(s.avatar!==avatar){avatar=s.avatar;save('avatar',avatar)}
 who.textContent=s.avatar+' '+s.name+(s.teams?(s.team?' · Team Weiß':' · Team Gold'):'');pts.textContent=s.phase==='LOBBY'?'':s.score+' Punkte';
 endAt=performance.now()+s.left;total=s.total;hot=s.phase==='QUESTION';bar.style.visibility=s.phase==='QUESTION'?'visible':'hidden';
 if(s.paused){hot=false;bar.style.visibility='hidden'}
 const key=s.phase+s.round+!!s.paused+!!s.leader+(s.paused?s.missing+'/'+s.goesOn+s.pausedBy:'')+(s.people?JSON.stringify([s.people,s.teams,s.roundsSet,s.minutes,s.estimates,s.bombs,s.seconds,s.level,s.tone,s.chosen]):'')+(s.phase==='LOBBY'?s.leadName+s.rules:'');if(key===shown)return;shown=key;
 if(s.paused){const names=s.missing.join(', ');if(s.goesOn)show(el('div',s.goesOn,'big gold pop'),el('h1','Gleich geht es weiter'),el('p',LOOK,'tip'));else show(el('div','⏸️','big pop'),el('h1','Pause'),
  el('p',names?'Wir warten auf '+names+'. Sobald alle zurück sind, geht es weiter.':s.mine?'Du hast angehalten.':s.pausedBy?s.pausedBy+' hat angehalten.':'Am großen Bildschirm wurde angehalten.'),
  s.leader||s.mine?btn(names?'Ohne '+names+' weitermachen':'Weiter',()=>act('resume'),'main'):'',s.leader?stop():'',quit())}
 else if(s.phase==='LOBBY'&&s.leader)lead(s);
 else if(s.phase==='LOBBY'){const c=el('button','Name und Gesicht ändern','link');c.onclick=()=>{editing=true;join()};show(el('div',s.avatar,'big pop'),el('h1','Du bist dabei, '+s.name+'!'),el('p',s.title,'gold'),el('p','Gleich geht es los. Spielleiter ist '+s.leadName+'.'),rules(s),c)}
 else if(s.phase==='READY')show(el('p','Frage '+(s.round+1)+(s.rounds?' von '+s.rounds:s.minutesLeft>0?' · noch '+s.minutesLeft+(s.minutesLeft===1?' Minute':' Minuten'):'')),el('h1',s.category,'gold pop'),holds(s),el('p',s.double?'Letzte Frage: Sie zählt doppelt!':'Mach dich bereit …'),el('p',LOOK,'tip'));
 else if(s.phase==='QUESTION')s.estimate?guess(s):ask(s);
 else if(s.phase==='REVEAL'){const ok=s.choice===s.right;if(navigator.vibrate)navigator.vibrate(ok?[40,60,40]:120);show(el('div',ok?'🎉':(s.choice<0?'⏰':'😬'),'big pop'),el('h1',s.estimate&&s.choice>=0?(ok?'Am nächsten dran! +':'Geschätzt: +')+s.gained:ok?'Richtig! +'+s.gained:(s.choice<0?'Zu langsam':'Leider falsch')),
  s.lost?el('p','💥 Die Bombe ist bei dir hochgegangen: '+s.lost+' Punkte weg!','bomb'):s.boom?el('p','💥 Die Bombe hat '+s.boom+' erwischt.'):holds(s),
  ok&&s.streak>1?el('p','🔥 '+s.streak+' richtige in Folge!','gold'):'',el('p',s.estimate?'Richtig war: '+s.solution+(s.guess?'. Du: '+s.guess:''):ok?'Du bist auf Platz '+s.rank+'.':'Richtig war: '+s.choices[s.right]),s.remark?el('p',s.remark,'say pop'):'',el('p',s.next,'tip'),...(s.leader?[btn('Überspringen',()=>act('next'),'main'),duo(hold(),stop())]:[hold()]))}
 else show(el('div',s.rank===1?'🏆':s.rank===2?'🥈':s.rank===3?'🥉':s.avatar,'big pop'),el('h1',s.rank===1?'Du hast gewonnen!':'Platz '+s.rank+' von '+s.players),el('p',s.score+' Punkte'),...(s.leader?[btn('Noch eine Runde',()=>act('start'),'main'),btn('Einstellungen',()=>act('lobby'),'link')]:[el('p','Vielleicht gibt es noch eine Runde.')]))}
const gone=()=>{shown='left';bar.style.visibility='hidden';pts.textContent='';show(el('div','👋','big pop'),el('h1','Bis bald!'),el('p','Die anderen spielen ohne dich weiter. Deine Punkte bleiben.'),btn('Doch wieder mitspielen',()=>{left=false;shown='';tick()},'main'))};
let busy=false,again=0;
async function tick(){
 if(left)return shown==='left'?0:gone();
 // A page nobody looks at counts as gone, so it does not ask either.
 if(busy||document.hidden)return;busy=true;clearTimeout(again);
 try{draw(await ask1('state?id='+encodeURIComponent(id)));fails=0}
 catch(e){if(++fails===4){shown='off';bar.style.visibility='hidden';show(el('h1','Verbindung weg'),el('p','Das Spiel wartet auf dich. Ist dein Handy im selben WLAN? Es geht von selbst weiter, dein Platz und deine Punkte bleiben. Klappt es nicht, scann den Code am großen Bildschirm.'),btn('Neu verbinden',()=>location.reload(),'main'))}}
 busy=false;again=setTimeout(tick,fails?350:550)}
// Put away or closed: the game stops at once and not only when this phone has been silent for a while.
const bye=()=>{if(!left)navigator.sendBeacon(base+'/bye',new URLSearchParams({id}))};
document.addEventListener('visibilitychange',()=>document.hidden?bye():tick());addEventListener('pagehide',bye);addEventListener('pageshow',tick);addEventListener('online',tick);
tick();
(function f(){bar.classList.toggle('hot',hot&&endAt-performance.now()<5000);bar.firstChild.style.width=Math.max(0,Math.min(100,(endAt-performance.now())/total*100))+'%';requestAnimationFrame(f)})();
</script></body></html>"""
}
