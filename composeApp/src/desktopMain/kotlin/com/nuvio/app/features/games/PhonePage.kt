package com.nuvio.app.features.games

/**
 * What every game's page on the phones has in common: how it looks, how somebody comes in, and how it
 * keeps in touch with the big screen. Names and questions are only ever set as text, never as markup.
 */
internal object PhonePage {
    /** [draw]: the game's own part. It has to bring a function draw(s) that shows one state. */
    fun of(title: String, icon: String, draw: String, style: String = ""): String = """<!doctype html>
<html lang="de"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, user-scalable=no">
<meta name="theme-color" content="#0b0b0d"><title>$title</title>
<style>
#ear{flex:none;width:44px;height:44px;border:0;border-radius:14px;background:#ffffff14;color:#fff;font-size:19px}#ear[hidden]{display:none}
.rows{white-space:pre-line}
@font-face{font-family:Show;src:url(%BASE%/font) format("woff2");font-weight:100 900;font-display:swap}
:root{color-scheme:dark;--glass:#ffffff12;--line:#ffffff1f}*{box-sizing:border-box;-webkit-tap-highlight-color:transparent;touch-action:manipulation}
html,body{height:100%}html{background:#08080b}body::before{content:"";position:fixed;inset:0;z-index:-1;background:radial-gradient(110% 60% at 50% -8%,var(--floor,#4a3712) 0,#101014 62%,#08080b 100%);will-change:transform}body{margin:0;user-select:none;-webkit-user-select:none;color:#f7f7fa;font-family:Show,system-ui,-apple-system,"Segoe UI",sans-serif;display:flex;flex-direction:column;
padding:max(14px,env(safe-area-inset-top)) 20px max(24px,env(safe-area-inset-bottom))}
header{display:grid;grid-template-columns:1fr auto 1fr;align-items:center;gap:14px;font-weight:500;font-size:16px;min-height:52px}header span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#pts{font-size:20px;font-weight:600;color:var(--light,#ffc857);background:var(--glass);border:1px solid var(--line);border-radius:99px;padding:9px 18px;font-variant-numeric:tabular-nums}#pts:empty{visibility:hidden}
#hold{justify-self:end;width:52px;height:52px;padding:0;border-radius:50%;background:var(--glass);border:1px solid var(--line);font-size:19px;visibility:hidden}#hold i{display:inline-block;width:5px;height:17px;margin:0 3px;border-radius:2px;background:#fff;vertical-align:middle}
#bar{flex:none;height:8px;border-radius:9px;background:#ffffff14;overflow:hidden;margin:16px 0 6px;visibility:hidden}#bar i{display:block;height:100%;width:100%;background:var(--light,#ffc857);border-radius:9px;transform-origin:left;will-change:transform}#bar.hot i{background:#ff5d5d}
#net{position:fixed;left:50%;top:max(74px,calc(env(safe-area-inset-top) + 64px));transform:translateX(-50%);z-index:60;background:#ffb020;color:#1d1400;font-weight:550;font-size:15px;border-radius:99px;padding:10px 20px;box-shadow:0 8px 30px #000a}#net[hidden]{display:none}
main{flex:1;display:flex;flex-direction:column;justify-content:center;gap:20px;text-align:center;padding:10px 0 16px}
h1{font-size:30px;font-weight:600;letter-spacing:-.01em;margin:0;line-height:1.15;text-wrap:balance;overflow-wrap:anywhere}h2{font-size:22px;font-weight:550;margin:6px 0;line-height:1.3;text-wrap:balance;overflow-wrap:anywhere}p{color:#b6b6c0;margin:0;font-size:17px;line-height:1.5;text-wrap:balance}
input{user-select:text;-webkit-user-select:text;font:inherit;font-size:21px;padding:18px;border-radius:20px;border:1px solid #ffffff2b;background:#00000059;color:#fff;text-align:center;width:100%}input:focus{outline:2px solid var(--light,#ffc857);outline-offset:2px}
button{font:inherit;font-weight:550;border:0;border-radius:20px;color:#fff;padding:16px;cursor:pointer;transition:transform .12s}button:active{transform:scale(.97)}
#go,.main{background:linear-gradient(135deg,#ffe08f,#ffb52e);color:#1d1400;box-shadow:0 10px 30px #ffb52e40;font-size:20px;font-weight:600;padding:20px}
.row{display:flex;flex-wrap:wrap;gap:12px;justify-content:center}.row button{background:var(--glass);border:1px solid var(--line);padding:13px 20px;font-size:17px;border-radius:99px}.row button.on{background:#ffc857;border-color:#ffc857;color:#1d1400}
h3{font-size:18px;font-weight:550;margin:14px 0 0;text-align:center}main.top{justify-content:flex-start;padding-top:14px}
.man{display:flex;align-items:center;gap:12px;text-align:left;background:var(--glass);border:1px solid var(--line);border-radius:18px;padding:12px 16px;font-weight:500;font-size:17px}.man span{flex:1;overflow-wrap:anywhere}.man button{background:#ffffff1a;font-size:16px;padding:12px 15px;border-radius:14px}.man.off{opacity:.5}
.duo{display:flex;justify-content:center;gap:18px;margin-top:22px}.duo:empty{display:none}
#foot{flex:none;display:flex;justify-content:flex-end;align-items:center;min-height:0;color:#a9a9b2;font-size:15px}#foot:empty{display:none}#foot button{width:auto;margin:14px 0 2px;padding:11px 20px;font-size:15px;font-weight:500;border-radius:99px;background:#ffffff14;color:#d9d9e0}#foot span{padding:25px 6px 12px}#foot button:disabled{opacity:.45}
.tip{color:#f4f4f6;font-weight:500}.say{background:#f7f3e8;color:#1d1400;font-weight:500;font-size:20px;border-radius:24px;padding:18px 22px;text-wrap:balance}.rules{background:var(--glass);border:1px solid var(--line);border-radius:24px;padding:20px 22px;text-align:center}.rules h3{margin:0 0 10px;color:var(--light,#ffc857)}.rules p{margin:12px 0 0;font-size:17px;color:#e6e6ec}.rules p:first-of-type{margin-top:0}
.faces{display:grid;grid-template-columns:repeat(3,1fr);gap:14px}.faces button{background:none;padding:4px;border-radius:50%;line-height:0}.faces button img{width:100%;height:auto;aspect-ratio:1}.faces button.on{background:#ffc857}.face{display:inline-block;width:1.7em;height:1.7em;vertical-align:middle}.big.face{display:block;width:min(52vw,210px);height:min(52vw,210px);margin:0 auto;animation:pop .5s cubic-bezier(.2,1.6,.4,1) both,alive 4.5s 1s ease-in-out infinite}.faces .on img{animation:alive 2.4s ease-in-out infinite}@keyframes alive{0%,62%,100%{transform:none}68%{transform:rotate(-9deg) translateY(-4%)}76%{transform:rotate(8deg) translateY(-2%)}84%{transform:rotate(-4deg)}}.faces button:disabled{opacity:.2}.bomb{background:#5a1a1a;color:#ffe3e3;border-radius:20px;padding:14px 18px;font-weight:550;font-size:18px}
.q{color:#fff;font-size:24px;font-weight:550;line-height:1.3;text-wrap:balance;margin:0;overflow-wrap:anywhere}.score{display:flex;flex-direction:column;gap:8px}.score div{display:flex;align-items:center;gap:10px;background:var(--glass);border-radius:16px;padding:11px 16px;font-weight:500;text-align:left}.score div span{flex:1;overflow-wrap:anywhere}.score .me{background:#ffc857;color:#1d1400}.score small{color:#5fd79a;font-size:15px}.score .me small{color:#1d6b3f}
.logo{display:block;width:min(100%,320px);aspect-ratio:12/7;margin:0 auto}
.stop{background:#ffffff14;border:1px solid var(--line);color:#ff9c9c;font-size:17px;font-weight:500;padding:18px;margin-top:14px}
#rc{background:#ffffff14;border:1px solid var(--line);color:#e6e6ec;font-size:17px;font-weight:500;padding:16px 22px;border-radius:99px;margin:4px auto 0}#rc[hidden]{display:none}
.link{background:none;color:#ffc857;font-size:17px}
.g{display:grid;grid-template-columns:1fr 1fr;gap:18px}.g.long{grid-template-columns:1fr;gap:16px}
.g button{font-size:20px;min-height:132px;border-radius:26px;overflow-wrap:anywhere;transition:opacity .2s,transform .1s}.g.long button{min-height:78px;font-size:19px;padding:16px 20px}
.c0{background:linear-gradient(150deg,#4d8dff,#2b62d9)}.c1{background:linear-gradient(150deg,#eda62b,#bd7a06)}.c2{background:linear-gradient(150deg,#33bd7a,#178451)}.c3{background:linear-gradient(150deg,#ee5a67,#bd2f3d)}.dim{opacity:.22}.pick{outline:4px solid #fff;outline-offset:3px}
.big{font-size:76px;font-weight:600;line-height:1.1}.pop{animation:pop .5s cubic-bezier(.2,1.6,.4,1) both}.gold{color:var(--light,#ffc857)}.g button{box-shadow:0 8px 22px #0006,inset 0 1px 0 #ffffff40;animation:pop .4s both}.g button:nth-child(2){animation-delay:.07s}.g button:nth-child(3){animation-delay:.14s}.g button:nth-child(4){animation-delay:.21s}
@keyframes pop{from{transform:scale(.6);opacity:0}}.dim{animation:none!important}.pick{animation:none!important}
@media (prefers-reduced-motion:reduce){*{animation:none!important}}
$style</style></head><body>
<header><span id="who">$title</span><b id="pts"></b><button id="ear" hidden aria-label="Musik auch hier" onclick="listen()">🔈</button><button id="hold" aria-label="Pause"><i></i><i></i></button></header><div id="bar"><i></i></div><main id="m"></main><footer id="foot"></footer><button id="rc" hidden onclick="remote()">🎮 Fernbedienung</button><div id="net" hidden>Verbinde neu …</div>
<script>${PhoneSigns}
${PhoneIcons}
const GAME='$title',ICON='$icon',REMOTE=${GameRemote.open != null};
const base=location.pathname.replace(/\/+${"$"}/,''),m=document.getElementById('m'),who=document.getElementById('who'),pts=document.getElementById('pts'),bar=document.getElementById('bar');
let id='',name='',avatar='',editing=false,asked=false,shown='',endAt=0,total=1,picked=-1,fails=0,hot=false,left=false,pend=null,faces=[],handy=false,seen='',cur=null,curAt=0;
// This phone's own lasting id, name and animal: it takes its place again by itself, also another day.
// Kept twice: every game may have another port, and only a cookie is the same for all of them.
const load=k=>{let v='';try{v=localStorage.getItem('quiz-'+k)||''}catch(e){}if(k==='name'||k==='avatar'||!v){const c=document.cookie.split('; ').find(c=>c.startsWith('quiz-'+k+'='));if(c)v=decodeURIComponent(c.slice(k.length+6))}return v},
 save=(k,v)=>{try{localStorage.setItem('quiz-'+k,v)}catch(e){}document.cookie='quiz-'+k+'='+encodeURIComponent(v)+';path=/;max-age=31536000;samesite=lax'};
id=load('id');if(id)save('id',id);name=load('name');avatar=load('avatar');
// Opened inside the app on the phone that runs the game: it plays with that device's own profile.
const own=new URLSearchParams(location.hash.slice(1));if(own.get('me')){id=own.get('me');save('id',id);name=name||own.get('name')||''}
if(!/^[a-z0-9]{16,40}${"$"}/.test(id)){id=[...crypto.getRandomValues(new Uint8Array(24))].map(b=>(b%36).toString(36)).join('');save('id',id)}
const enter=(n,more)=>post('join',{name:n,key:id,avatar,...more}).then(r=>{if(r.pin)throw {pin:r.pin,wrong:r.wrong};if(!r.id)return false;if(!more||!more.profile&&!more.pass){name=n;save('name',n)}return true});
const el=(t,x,c)=>{const e=document.createElement(t);if(x!=null)e.textContent=x;if(c)e.className=c;return e};
// The game's logo; if it does not arrive, its name does the job.
const logo=()=>{const i=el('img',null,'logo pop');i.alt=GAME;i.src=base+'/logo';i.onerror=()=>i.replaceWith(el('div',ICON,'big'),el('h1',GAME,'gold'));return i};
// Everybody's dumb picture instead of the little sign.
const FACE='${QuizFaces.all.joinToString(" ")}'.split(' ');
const pic=(a,c)=>{const n=FACE.indexOf(a);if(n<0)return el('div',a,c);const i=el('img',null,(c?c+' ':'')+'face');i.alt='';i.src=base+'/face/'+n;i.onerror=()=>i.replaceWith(el('div',a,c));return i};
const named=(e,a,t)=>e.replaceChildren(pic(a),' '+t);
const show=(...n)=>{m.className='';m.replaceChildren(...n)};
// No request may hang: after two and a half seconds without an answer the next one goes out.
const ask1=(u,o)=>{const c=new AbortController(),t=setTimeout(()=>c.abort(),2500);return fetch(base+'/'+u,{...o,signal:c.signal,cache:'no-store'}).then(r=>{if(!r.ok)throw 0;return r.json()}).finally(()=>clearTimeout(t))};
const post=(p,d)=>ask1(p,{method:'POST',body:new URLSearchParams(d)});
function picker(){
 const box=el('div',null,'faces'),say=el('p','');const mark=()=>{say.textContent=(faces.find(f=>f[0]===avatar)||[])[1]||'Such dir ein Gesicht aus.';[...box.children].forEach((b,i)=>b.classList.toggle('on',faces[i][0]===avatar))};
 faces.forEach(([f,t,taken])=>{const b=btn('',()=>{avatar=f;save('avatar',f);mark()});b.append(pic(f));b.disabled=!!taken;b.setAttribute('aria-label',t);box.append(b)});mark();return faces.length?[box,say]:[]}
const digits=(hint)=>{const p=el('input');p.type='tel';p.inputMode='numeric';p.maxLength=4;p.autocomplete='off';p.placeholder=hint;p.setAttribute('aria-label',hint);p.oninput=()=>{p.value=p.value.replace(/\D/g,'');if(p.done&&p.value.length===4)p.done()};return p};
// This phone is not known: four digits open the profile, so nobody plays as somebody else.
function unlock(n,face,profile,wrong){
 editing=true;const p=digits('Dein Code'),say=el('p',wrong?'Das war der falsche Code. Probier es noch einmal.':'Mit welchen 4 Ziffern hast du dein Profil geschützt?',wrong?'RED tip':'');
 p.style.fontSize='34px';p.style.letterSpacing='.4em';
 p.done=()=>{p.disabled=true;enter(n,{pin:p.value,...(profile?{profile}:{})}).then(ok=>{if(!ok){say.textContent='Die Runde ist leider voll.';p.disabled=false;return}name=n;save('name',n);editing=false;asked=true;shown='';tick()}).catch(e=>{if(e&&e.pin)unlock(n,face,profile||e.pin,true);else{say.textContent='Keine Verbindung. Bist du im selben WLAN?';p.disabled=false}})};
 show(face?pic(face,'big'):el('div','🔒','big'),el('h1','Hallo '+n+'!'),say,p,btn('Das bin ich nicht',()=>{editing=false;asked=true;name='';shown='';tick()},'link'));p.focus()}
function join(gone,profiles){
 const back=editing,typed=m.querySelector('input')?.value;
 const i=el('input');i.maxLength=14;i.value=typed||name;i.placeholder='Dein Name';i.autocomplete='off';
 const b=el('button','Mitspielen');b.id='go';
 const say=el('p',handy?'Gib deinen Namen ein, dann bist du dabei.':'Gib deinen Namen ein und schau dann auf den großen Bildschirm.');
 const pin=digits(back?'Neuer Code (leer: bleibt, wie er ist)':'Eigener Code, 4 Ziffern (wenn du magst)');
 const go=async(n,more)=>{if(!more){if(pin.value.length===4)more={pin:pin.value};else if(pin.value){say.textContent='Der Code braucht genau 4 Ziffern. Oder lass ihn einfach leer.';pin.focus();return}}b.disabled=true;try{if(await enter(n,more)){editing=false;shown='';tick()}else say.textContent='Die Runde ist leider voll.'}
  catch(e){if(e&&e.pin)return unlock(n,'',e.pin,!!(more&&more.pin));say.textContent='Keine Verbindung. Bist du im selben WLAN?'}b.disabled=false};
 b.onclick=()=>i.value.trim()?go(i.value.trim()):i.focus();
 i.onkeydown=e=>{if(e.key==='Enter')b.click()};
 // Someone is missing: one tap takes the place back, with all points, also in another browser.
 const mine=(gone||[]).map(n=>btn('Ich bin '+n,()=>enter(n).then(()=>{shown='';tick()}).catch(e=>{if(e&&e.pin)unlock(n,'',e.pin)}),'main'));
 // Known from before, but not on this phone: one tap brings the profile back.
 const known=!back&&!mine.length&&(profiles||[]).length?[el('h2','Warst du schon einmal dabei?'),row(...profiles.map(([p,n,a,has])=>btn((has?'🔒 ':'')+n,()=>has?unlock(n,a,p):go(n,{profile:p})))),el('p','Oder neu dabei:')]:[];
 show(logo(),...(mine.length?[el('p','Warst du gerade noch dabei?'),...mine,el('p','Oder neu einsteigen:')]:known),...(known.length||mine.length?[]:[say]),i,pin,...picker(),b);
 if(known.length)m.append(say);
 if(back){const c=el('button','Abbrechen','link');c.onclick=()=>{editing=false;shown='';tick()};m.append(c)}
 else{const c=btn('Ich habe einen Spielerpass','','link');c.onclick=()=>{const t=el('input');t.placeholder='Pass hier einfügen';t.autocomplete='off';c.replaceWith(t,btn('Pass übernehmen',()=>t.value.trim()?go(name||'Gast',{pass:t.value.trim()}):t.focus(),'main'));t.focus()};m.append(c)}}
// The own profile to take along: copied, because this page may not reach the clipboard any other way.
async function passport(){try{const p=(await post('pass',{id})).pass,t=el('input');t.value=p;t.readOnly=true;const say=el('p','Schick dir den Pass selbst, zum Beispiel per WhatsApp. Beim Spielen woanders fügst du ihn ein, dann sind Name, Gesicht und Siege da.');
 editing=true;show(el('div','🪪','big pop'),el('h1','Dein Spielerpass','gold'),say,t,btn('Kopieren',()=>{t.focus();t.select();t.setSelectionRange(0,9999);say.textContent=document.execCommand('copy')?'Kopiert! Schick ihn dir jetzt selbst.':'Halt auf das Feld gedrückt und wähl Kopieren.'},'main'),btn('Zurück',()=>{editing=false;shown='';tick()},'link'))}catch(e){}}
// The music on this phone too, for everybody who likes it: a quiet corner, headphones, a loud room.
let ear=load('ear')==='1',tune=null,heard=0,hush=0;
const voice=()=>{if(!tune){tune=new Audio();tune.loop=true;tune.play().catch(()=>{})}};
const hear=s=>{const b=document.getElementById('ear');b.hidden=s.air===undefined||!s.air&&!ear;b.textContent=ear?'🔊':'🔈';
 if(!ear||!s.air){clearTimeout(hush);if(tune)tune.pause();heard=0;return}if(s.air===heard)return;heard=s.air;
 fetch(base+'/song/'+s.air).then(r=>r.ok?r.blob():null).then(x=>{if(!x||!cur||cur.air!==s.air||!ear)return;voice();if(tune.src)URL.revokeObjectURL(tune.src);tune.src=URL.createObjectURL(x);tune.preservesPitch=false;tune.playbackRate=s.airSpeed||1;tune.play().catch(()=>{});clearTimeout(hush);if(s.airSeconds<=10)hush=setTimeout(()=>tune.pause(),s.airSeconds*1000)}).catch(()=>{heard=0})};
const listen=()=>{ear=!ear;save('ear',ear?'1':'0');if(ear)voice();heard=0;if(cur)hear(cur)};
if(ear)addEventListener('pointerdown',voice,{once:true});
// Phones that fall asleep would stop the game for everyone: a silent clip keeps the screen on from the first tap.
let clip;const wake=()=>{if(!clip){clip=el('video');clip.setAttribute('playsinline','');clip.loop=true;clip.style.cssText='position:fixed;width:1px;height:1px;opacity:.01;pointer-events:none';
 clip.src='data:video/mp4;base64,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';document.body.append(clip)}if(clip.paused)clip.play().catch(()=>{})};
document.addEventListener('click',wake);
// The finger that is still down from the page before must never press something on the new one.
let freshAt=0,downOk=true,lastPage='',lastStep='';
m.addEventListener('pointerdown',e=>{downOk=performance.now()>=freshAt||!!e.target.closest('.buzz,.sec,canvas,input');if(!downOk)e.stopPropagation()},true);
m.addEventListener('click',e=>{const ok=downOk&&(performance.now()>=freshAt||!!e.target.closest('.buzz,input'));downOk=true;if(!ok){e.stopPropagation();e.preventDefault()}},true);
const settle=s=>{const page=[s.phase,s.round,s.stage,!!s.paused,s.title].join(),step=[s.turn,s.step,s.room,s.hand&&s.hand[0]].join();if(page!==lastPage)freshAt=performance.now()+450;else if(step!==lastStep)freshAt=performance.now()+180;lastPage=page;lastStep=step};
// What goes out again and again stops as soon as the game is somewhere else.
const spot=()=>cur?[cur.phase,cur.round,cur.stage,cur.turn,cur.step,cur.room].join():'';
const sure=(where,what,n=0,at=spot())=>{if(at===spot())post(where,{id,...what}).catch(()=>{if(n<20)setTimeout(()=>sure(where,what,n+1,at),150)})};
const act=(what,value='')=>{post('control',{id,do:what,value}).then(tick).catch(()=>{})};
const btn=(t,f,c)=>{const b=el('button',t,c);b.onclick=f;return b};
${GameWish.script}
const swap=s=>btn('Anderes Spiel wählen',()=>{const o=el('div');o.style.cssText='position:fixed;inset:0;z-index:50;background:#0b0b0df5;overflow:auto;padding:22px 18px;display:flex;flex-direction:column;gap:10px';
 o.append(el('h1','Was spielt ihr?'),...GAMES.filter(([k])=>k!==(document.body.dataset.own||'')&&(!/^(musik|film)quiz$/.test(k)||(s.categories||[]).some(c=>c.startsWith(k[0]==='m'?'🎵':'🎬')))).map(([k,n])=>{const b=btn(n,()=>{act('game',k);o.innerHTML='';o.append(el('h1','Gleich geht es weiter …'));setTimeout(()=>o.remove(),4000)});b.style.background='#2a251b';return b}),btn('Zurück',()=>o.remove(),'link'));document.body.append(o)},'link');
// Ending the round is only there while the game stands still, far away from the answers, and takes a second tap.
const stop=()=>{if(!cur||!cur.paused)return '';const b=btn('Runde beenden',()=>{if(b.sure)return act('finish');b.sure=1;b.textContent='Wirklich beenden?';setTimeout(()=>{b.sure=0;b.textContent='Runde beenden'},3000)},'stop');return b};
const quit=()=>{const b=btn('Ich höre auf',()=>{if(b.sure){left=true;return act('leave')}b.sure=1;b.textContent='Wirklich aufhören?';setTimeout(()=>{b.sure=0;b.textContent='Ich höre auf'},3000)},'link');return b};
// The pause has one place, up in the corner, so nobody hits it by mistake while tapping fast.
const hold=()=>'';
const corner=s=>{const b=document.getElementById('hold');b.onclick=()=>act('pause');b.style.visibility=s&&s.known&&!s.paused&&s.phase!=='LOBBY'&&s.phase!=='END'?'visible':'hidden';const r=document.getElementById('rc');r.hidden=!(REMOTE&&s&&s.known&&s.leader&&!handy&&(s.paused||s.phase==='LOBBY'||s.phase==='END'))};
// To the remote control of the app and, from there, back into the game.
const remote=async()=>{const b=document.getElementById('rc');b.textContent='…';for(let n=0;n<12;n++){try{const r=await post('remote',{id});if(r.at){location.href=r.at+'#g='+encodeURIComponent(location.href.split('#')[0]);break}}catch(e){}await new Promise(f=>setTimeout(f,400))}setTimeout(()=>{b.textContent='🎮 Fernbedienung'},1500)};
const duo=(...b)=>{const r=el('div',null,'duo');r.append(...b);return r};
// Everyone's points, on the phones when there is no big screen.
const score=t=>{const b=el('div',null,'score');t.forEach(([n,p,add,me],i)=>{const r=el('div',null,me?'me':'');r.append(el('b',i+1+'.'),el('span',n));if(+add>0)r.append(el('small','+'+add));r.append(el('b',p));b.append(r)});return b};
// A tap on the own points shows those of everybody; the next one puts them away.
let board=null;const points=s=>{pts.onclick=()=>{if(board){board.remove();board=null;return}if(!cur||!cur.table)return;board=el('div');board.style.cssText='position:fixed;left:12px;right:12px;top:64px;z-index:40;max-height:72vh;overflow:auto;background:#141417f7;border:1px solid #3a3a40;border-radius:18px;padding:14px;box-shadow:0 14px 44px #000c';board.onclick=pts.onclick;document.body.append(board);points(cur)};
 if(board){if(!s||!s.table){board.remove();board=null}else board.replaceChildren(el('h2','Punktestand'),score(s.table))}};
// To go on without waiting: small, down in the corner where no answer ever is, asleep for a moment on every new page, and it takes more than half of all.
let may='',footAt='';const skip=t=>{may=t;return ''};
const foot=s=>{const f=document.getElementById('foot'),at=spot(),on=may&&s.known&&!s.paused&&s.skipNeed,k=on?[at,may,s.skipped,s.skips,s.skipNeed].join():'';if(f.dataset.k===k)return;f.dataset.k=k;if(!on)return f.replaceChildren();
 if(s.skipped)return f.replaceChildren(el('span',s.skips+' von '+s.skipNeed+' wollen weiter'));
 const b=btn(may+(s.skipNeed>1?' · '+s.skips+'/'+s.skipNeed:''),()=>{b.disabled=true;act('next')});if(at!==footAt){footAt=at;b.disabled=true;setTimeout(()=>{b.disabled=false},1000)}f.replaceChildren(b)};
const row=(...b)=>{const r=el('div',null,'row');r.append(...b);return r};
$draw
const gone=()=>{shown='left';corner();bar.style.visibility='hidden';pts.textContent='';show(el('div','👋','big pop'),el('h1','Bis bald!'),el('p','Die anderen spielen ohne dich weiter. Deine Punkte bleiben.'),btn('Doch wieder mitspielen',()=>{left=false;shown='';tick()},'main'))};
let busy=false,again=0,failAt=0;const net=document.getElementById('net');
async function tick(){
 if(left)return shown==='left'?0:gone();
 // A page nobody looks at counts as gone, so it does not ask either.
 // Something was closed here: the last state is shown at once, without waiting for the network.
 if(!shown&&cur&&cur.known){cur.left=Math.max(0,cur.left-(performance.now()-curAt));curAt=performance.now();draw(cur)}
 if(busy||document.hidden)return;busy=true;clearTimeout(again);
 try{const s=await ask1('state?id='+encodeURIComponent(id)+'&v='+encodeURIComponent(shown?seen:''));
  seen=s.v||'';handy=!!s.handy;cur=s;curAt=performance.now();hear(s);
  // Another game was opened on the big screen: this page comes along.
  if(s.game&&s.game!==GAME)return location.reload();corner(s);if(s.light){const r=document.documentElement.style;r.setProperty('--light','#'+s.light);r.setProperty('--floor','#'+s.floor)}if(s.known)settle(s);draw(s);foot(s);fails=0;net.hidden=true}
 catch(e){if(!fails++)failAt=performance.now();const off=performance.now()-failAt;net.hidden=off<1200||shown==='off';if(off>8000&&shown!=='off'){net.hidden=true;shown='off';bar.style.visibility='hidden';show(el('h1','Verbindung weg'),el('p','Das Spiel wartet auf dich. Ist dein Handy im selben WLAN? Es geht von selbst weiter, dein Platz und deine Punkte bleiben. Klappt es nicht, scann den Code noch einmal.'),btn('Neu verbinden',()=>location.reload(),'main'))}}
 // The next question goes out at once: the game answers as soon as there is something new.
 busy=false;again=setTimeout(tick,fails?350:15)}
// Put away or closed: the game stops at once and not only when this phone has been silent for a while.
const bye=()=>{if(!left)navigator.sendBeacon(base+'/bye',new URLSearchParams({id}))};
document.addEventListener('visibilitychange',()=>document.hidden?bye():tick());addEventListener('pagehide',bye);addEventListener('pageshow',tick);addEventListener('online',tick);
tick();
(function f(){if(bar.style.visibility==='visible'){const l=endAt-performance.now();bar.classList.toggle('hot',hot&&l<5000);bar.firstChild.style.transform='scaleX('+Math.max(0,Math.min(1,l/total))+')'}requestAnimationFrame(f)})();
</script>${ArchiTouch.html}</body></html>"""
}
