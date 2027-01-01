package com.nuvio.app.features.games

/** One page on the phones for all small games: it draws whatever blocks the game sends. */
internal object PartyPage {
    private const val STYLE = """
.t{display:grid;grid-template-columns:repeat(auto-fill,minmax(74px,1fr));gap:14px}.t>*{position:relative;aspect-ratio:5/7;border-radius:14px;border:2px solid #ffffff2e;color:#fff;font-weight:900;font-size:30px;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:2px;overflow:hidden}
.t>:not(.e):not(.c4){background-image:linear-gradient(160deg,#ffffff38,#0000 45%,#00000038);box-shadow:0 5px 12px #0007}.t button:active{transform:scale(.94)}.t small{font-size:12px;font-weight:600;line-height:1.15;overflow-wrap:anywhere}.t .e{background:#ffffff0d;border-style:dashed}.t .c4{background:linear-gradient(135deg,#1c1c20,#4a3a10)}.t button:disabled{opacity:.45}.t .on{border-color:#ffc857;box-shadow:0 0 0 2px #ffc857}
.t.w{display:flex;flex-wrap:wrap;justify-content:center}.t.w>*{aspect-ratio:auto;font-size:17px;padding:9px 14px}
.o{display:grid;gap:16px}.o button{background:var(--glass);border:1px solid var(--line);font-size:19px;padding:20px 12px;overflow-wrap:anywhere}.o button.on{background:linear-gradient(#ffd77d,#f0ab2e);color:#241a05}.o button:disabled{opacity:.35}.o button.c0{background:#2f6fd6}.o button.c1{background:#c98a12}.o button.c2{background:#219a63}.o button.c3{background:#cf3f4c}
.d{display:flex;flex-wrap:wrap;gap:16px;justify-content:center}.d>*{width:84px;height:84px;padding:0;border-radius:18px;background:#f7f3e8;display:grid;grid-template-columns:repeat(3,1fr);grid-template-rows:repeat(3,1fr);padding:12px}.d i{width:15px;height:15px;border-radius:50%;background:#241a05;place-self:center}.d .on{background:#ffc857;box-shadow:0 0 0 4px #fff}
.PLAIN{color:#f5f5f7}.GOLD{color:#ffc857;font-weight:700}.RED{color:#ff7a7a;font-weight:700}
.pens,.tools{display:flex;justify-content:center;gap:10px}.pens button{flex:0 1 40px;min-width:0;aspect-ratio:1;padding:0;border-radius:50%;border:3px solid #ffffff40}.pens .on{border-color:#fff;transform:scale(1.15)}.tools button{flex:0 1 50px;min-width:0;aspect-ratio:1;padding:0;border-radius:50%;background:var(--glass);border:1px solid var(--line);font-size:20px;display:grid;place-items:center}.tools i{display:block;border-radius:50%;background:#fff}.tools .on{border-color:#ffc857;background:#ffc85733}
canvas{width:100%;touch-action:none;border-radius:16px;display:block}.draw{aspect-ratio:1;background:#f7f3e8}
.f{display:block}.f b{display:block;margin-bottom:7px;font-size:16px;color:#ffc857}.f input{margin:0}
.p{display:flex;flex-direction:column;gap:9px}.p div{display:flex;gap:12px;background:#ffffff0d;border-radius:16px;padding:12px 16px;text-align:left}.p b{flex:1;overflow-wrap:anywhere}.p span{color:#c9c9d0;max-width:62%;text-align:right;overflow-wrap:anywhere}.p .on{outline:2px solid #ffc857}.p .off{opacity:.45;text-decoration:line-through}
.sec{background:var(--glass);border:1px solid var(--line);width:100%;min-height:130px;font-size:19px;white-space:pre-line;touch-action:none}.sec.open{background:#4a3712}"""

    fun of(kind: PartyKind): String = PhonePage.of(
        title = kind.title, icon = kind.icon, style = STYLE,
        draw = """const INK=['#1d1d22','#d23b46','#2563c9','#1f8a55','#e58a12','#7a3fc9','#7a4a22','#f7f3e8'];
let telling=0,turnOn=false,ink=0,pen=14,mineS=[],mineR=-1,texts={};
const move=(what,value)=>{const n=Math.random().toString(36).slice(2),go=()=>post('act',{id,do:what,value,n});if(navigator.vibrate)navigator.vibrate(15);return go().catch(go).then(r=>{shown='';tick();return r.ok}).catch(()=>false)};
const strokes=(c,list)=>{const g=c.getContext('2d'),k=c.width/1000;g.clearRect(0,0,c.width,c.width);g.lineCap=g.lineJoin='round';list.forEach(t=>{const [i,w,p]=t.split(';'),n=(p||'').split(',').map(Number);if(n.length<2)return;g.strokeStyle=INK[i]||INK[0];g.lineWidth=w*k;g.beginPath();g.moveTo(n[0]*k,n[1]*k);for(let j=2;j+1<n.length;j+=2)g.lineTo(n[j]*k,n[j+1]*k);if(n.length<4)g.lineTo(n[0]*k+.1,n[1]*k);g.stroke()})};
const size=(c,r)=>{const w=Math.round(Math.min(900,(m.clientWidth||360)*Math.min(2,devicePixelRatio||1)));c.width=w;c.height=Math.round(w*r)};
function pad(round){
 if(mineR!==round){mineR=round;mineS=[]}
 const c=el('canvas',null,'draw');size(c,1);strokes(c,mineS);let line=null,last=0;
 const pos=e=>{const b=c.getBoundingClientRect(),f=v=>Math.max(0,Math.min(1000,Math.round(v*1000)));return[f((e.clientX-b.left)/b.width),f((e.clientY-b.top)/b.height)]};
 const send=()=>post('act',{id,do:'stroke',value:mineS[mineS.length-1]}).catch(()=>{});
 c.onpointerdown=e=>{c.setPointerCapture(e.pointerId);line=pos(e);mineS.push(ink+';'+(ink===7?60:pen)+';'+line.join());strokes(c,mineS)};
 c.onpointermove=e=>{if(!line)return;const p=pos(e),n=line.length;if(Math.hypot(p[0]-line[n-2],p[1]-line[n-1])<7)return;line.push(...p);mineS[mineS.length-1]=ink+';'+(ink===7?60:pen)+';'+line.join();strokes(c,mineS);if(line.length>1000){send();line=p;mineS.push(ink+';'+(ink===7?60:pen)+';'+p.join())}};
 c.onpointerup=c.onpointercancel=()=>{if(line){line=null;send()}};
 const pens=row(...INK.slice(0,7).map((x,i)=>{const b=btn('',()=>{ink=i;mark()},'');b.style.background=x;b.setAttribute('aria-label','Farbe '+(i+1));return b}));pens.className='pens';
 const tools=row(...[[7,'dünn'],[16,'mittel'],[40,'dick']].map(([w,t])=>{const b=btn('',()=>{pen=w;if(ink===7)ink=0;mark()});b.append(el('i'));b.firstChild.style.cssText='width:'+(w/2+6)+'px;height:'+(w/2+6)+'px';b.setAttribute('aria-label',t);b.w=w;return b}),btn('🧽',()=>{ink=7;mark()}),btn('↩︎',()=>{mineS.pop();strokes(c,mineS);post('act',{id,do:'undo',value:''}).catch(()=>{})}),btn('🗑️',()=>{if(!mineS.length)return;mineS=[];strokes(c,mineS);post('act',{id,do:'clear',value:''}).catch(()=>{})}));tools.className='tools';
 const mark=()=>{[...pens.children].forEach((q,j)=>q.classList.toggle('on',j===ink));[...tools.children].forEach(q=>q.classList.toggle('on',q.w?q.w===pen&&ink!==7:q.textContent==='🧽'&&ink===7))};mark();
 return[c,pens,tools]}
const PIPS={1:[4],2:[0,8],3:[0,4,8],4:[0,2,6,8],5:[0,2,4,6,8],6:[0,2,3,5,6,8]};
const field=(k,max,hint)=>{const i=el('input');i.maxLength=max;i.placeholder=hint;i.autocomplete='off';i.value=texts[k]||'';i.oninput=()=>texts[k]=i.value;return i};
function part(b){const k=b[0];
 if(k==='title')return[el('h1',b[1])];if(k==='line')return b[1]?[el('p',b[1],b[2])]:[];if(k==='big')return[el('div',b[1],'big')];
 if(k==='choices'){const o=el('div',null,'o');o.style.gridTemplateColumns='repeat('+Math.max(1,b[2])+',1fr)';b[3].forEach(([v,t,on,ok,c])=>{const x=btn(t,()=>move(b[1],v),(on?'on ':'')+(c>=0?'c'+c:''));x.disabled=!ok;o.append(x)});return[o]}
 if(k==='ask'){const i=field(b[1]+b[5],b[4],b[2]),go=btn(b[3],()=>i.value.trim()?move(b[1],i.value.trim()).then(ok=>{if(ok)delete texts[b[1]+b[5]]}):i.focus(),'main');i.onkeydown=e=>{if(e.key==='Enter')go.click()};return[i,go]}
 if(k==='form'){const all=b[2].map((f,n)=>{const i=field(b[1]+b[5]+'.'+n,b[4],'…');i.setAttribute('aria-label',f);return i}),word=()=>{go.textContent=all.every(i=>i.value.trim())?b[3]:b[3].startsWith('STOPP')?'So abgeben':b[3]};all.forEach(i=>i.addEventListener('input',()=>{word();clearTimeout(telling);telling=setTimeout(()=>post('act',{id,do:'typed',value:all.filter(x=>x.value.trim()).length,n:Math.random().toString(36).slice(2)}).catch(()=>{}),500)}));const go=btn(b[3],()=>{clearTimeout(telling);move(b[1],all.map(i=>i.value.replace(/\n/g,' ')).join('\n'))},'main');word();all.forEach((i,n)=>i.onkeydown=e=>{if(e.key==='Enter')(all[n+1]||i).focus()});return[...all.map((i,n)=>{const f=el('label',null,'f');f.append(el('b',b[2][n]),i);return f}),go]}
 if(k==='tiles'){const t=el('div',null,'t'+(b[3].some(x=>x[1].length>3)?' w':''));b[3].forEach(([v,l,s,c,ok,on])=>{const x=el(b[1]&&ok?'button':'div',l,(c<0?'e':'c'+c)+(on?' on':''));if(s)x.append(el('small',s));if(b[1]&&ok)x.onclick=()=>move(b[1],v);t.append(x)});if(!t.classList.contains('w')&&b[3].length<7)t.style.gridTemplateColumns='repeat('+Math.max(4,b[3].length)+',1fr)';return b[2]?[el('h3',b[2]),t]:[t]}
 if(k==='dice'){const d=el('div',null,'d');b[2].forEach(([n,on,ok],i)=>{const x=el(ok?'button':'div',null,on?'on':'');x.setAttribute('aria-label','Würfel '+n);for(let j=0;j<9;j++)x.append(PIPS[n].includes(j)?el('i'):el('span'));if(ok)x.onclick=()=>move(b[1],i);d.append(x)});return[d]}
 if(k==='people'){const p=el('div',null,'p');b[1].forEach(([n,t,on,off])=>{const r=el('div',null,(on?'on ':'')+(off?'off':''));r.append(el('b',n),el('span',t));p.append(r)});return[p]}
 if(k==='secret'){const s=el('button','🤫 '+b[1]+'\nHalten zum Ansehen','sec'),on=v=>{s.classList.toggle('open',v);s.textContent=v?b[2]:'🤫 '+b[1]+'\nHalten zum Ansehen'};s.onpointerdown=()=>on(true);s.onpointerup=s.onpointerleave=s.onpointercancel=()=>on(false);s.oncontextmenu=e=>e.preventDefault();return[s]}
 if(k==='drawing'){if(!b[2])return pad(b[1]);const c=el('canvas',null,'draw');size(c,1);strokes(c,b[2]);return[c]}
 return[]}
const rules=s=>{const r=el('div',null,'rules');r.append(el('h3','So geht’s'),...(s.rules||[]).map(t=>el('p',t)));return r};
const need=n=>n===1?'Es fehlt noch 1 Mitspieler.':'Es fehlen noch '+n+' Mitspieler.';
function lead(s){
 const people=s.people.map(([n,a,t,off,own])=>{const r=el('div',null,'man'+(off?' off':''));r.append(el('span',a+' '+n+(own?' 👑':'')));if(!own)r.append(btn('👑',()=>act('lead',n)),btn('✕',()=>act('remove',n)));return r});
 const again=m.classList.contains('top'),y=scrollY,go=btn('Los geht’s!',()=>act('start'),'main');if(s.needed){go.disabled=true;go.style.opacity=.4}
 show(el('h1','Du bist Spielleiter 👑'),s.record?el('p',s.record,'tip'):'',go,s.needed?el('p',need(s.needed)):'',rules(s),el('h3','Mitspieler'),...people,
  ...s.options.flatMap(([k,t,now,all,multi])=>[el('h3',t),row(...all.map(([v,l])=>btn(l,()=>act('set-'+k,multi?now^(1<<v):v),(multi?now>>v&1:v===now)?'on':'')))]),
  el('h3','Extras'),row(s.canBot?btn('🧛 Alucard spielt mit',()=>act('bot',s.bot?'0':'1'),s.bot?'on':''):'',btn('Sprüche',()=>act('talk',s.talk?'0':'1'),s.talk?'on':'')),
  btn('Name und Gesicht ändern',()=>{editing=true;join()},'link'),swap(s),btn('Mein Spielerpass',passport,'link'));m.className='top';if(again)scrollTo(0,y)}
function draw(s){
 if(s.faces)faces=s.faces;if(s.known&&!name)name=s.name;if(s.known&&s.phase==='PLAY')editing=false;if(editing)return;
 if(!s.known){
  if(name&&!asked&&!s.removed){asked=true;enter(name).then(()=>{shown='';tick()}).catch(e=>{if(e&&e.pin)unlock(name,avatar,e.pin);else asked=false});return}
  const gone=s.paused?s.missing:[],k='join'+gone+JSON.stringify(s.profiles||[]);
  if(shown!==k){shown=k;who.textContent=GAME;pts.textContent='';bar.style.visibility='hidden';join(gone,s.profiles)}return}
 asked=false;if(s.avatar!==avatar){avatar=s.avatar;save('avatar',avatar)}
 named(who,s.avatar,s.name);pts.textContent=s.phase==='LOBBY'?'':s.points+(s.points===1?' Punkt':' Punkte');
 const clock=s.phase==='PLAY'&&!s.paused&&s.total>0;endAt=performance.now()+s.left;total=s.total||1;hot=clock;bar.style.visibility=clock?'visible':'hidden';
 const {left:l,moves,v,total:tt,...rest}=s,key=JSON.stringify(rest);if(key===shown)return;const same=shown[0]==='{';shown=key;
 if(s.paused){turnOn=false;const names=s.missing.join(', ');if(s.goesOn)show(el('div',s.goesOn,'big gold pop'),el('h1','Gleich geht es weiter'));else show(el('div','⏸️','big pop'),el('h1','Pause'),
  el('p',names?'Wir warten auf '+names+'. Sobald alle zurück sind, geht es weiter.':s.mine?'Du hast angehalten.':s.pausedBy?s.pausedBy+' hat angehalten.':'Das Spiel wurde angehalten.'),
  s.leader||s.mine?btn(names?'Ohne '+names+' weitermachen':'Weiter',()=>act('resume'),'main'):'',s.leader?stop():'',quit())}
 else if(s.phase==='LOBBY'&&s.leader)lead(s);
 else if(s.phase==='LOBBY')show(pic(s.avatar,'big pop'),el('h1','Du bist dabei, '+s.name+'!'),el('p',GAME,'gold'),s.record?el('p',s.record,'tip'):'',el('p',s.needed?need(s.needed):'Gleich geht es los. Spielleiter ist '+s.leadName+'.'),rules(s),btn('Name und Gesicht ändern',()=>{editing=true;join()},'link'),btn('Mein Spielerpass',passport,'link'));
 else if(s.phase==='PLAY'){
  // Whoever is drawing keeps the pencil, whatever happens around it.
  const pen=(s.hand||[]).find(b=>b[0]==='drawing'&&!b[2]);if(pen&&same&&mineR===pen[1]&&m.querySelector('.draw'))return;
  const y=scrollY,f=document.activeElement,fi=f&&f.tagName==='INPUT'?[...m.querySelectorAll('input')].indexOf(f):-1,my=(s.hand||[]).some(b=>b[0]==='title'&&/^Du bist dran/.test(b[1]));
  if(my&&!turnOn&&navigator.vibrate)navigator.vibrate([60,60,60]);turnOn=my;
  const own=(s.hand||[]).map(b=>b[0]),stage=(s.stage||[]).filter(b=>!own.includes(b[0])||b[0]==='line');
  show(...(s.watching?[el('p','Du schaust zu und bist beim nächsten Spiel dabei.','tip')]:(s.hand||[]).flatMap(part)),...(stage.length?[el('h3','Am Tisch'),...stage.flatMap(part)]:[]),s.said?el('div','🧛 '+s.said,'say'):'',duo(hold(),''));m.className='top';
  if(fi>=0){const i=m.querySelectorAll('input')[fi];if(i){i.focus();i.setSelectionRange(i.value.length,i.value.length)}}if(same)scrollTo(0,y)}
 else{texts={};show(pic(s.won?'🏆':s.avatar,'big pop'),el('h1',s.won?'Du hast gewonnen!':'Das war’s!'),el('p',s.ending),s.table.length?score(s.table):'',s.said?el('div','🧛 '+s.said,'say'):'',
   ...(s.leader?[btn('Noch ein Spiel',()=>act('start'),'main'),btn('Einstellungen',()=>act('lobby'),'link')]:[el('p','Vielleicht gibt es noch ein Spiel.')]))}}""",
    )
}
