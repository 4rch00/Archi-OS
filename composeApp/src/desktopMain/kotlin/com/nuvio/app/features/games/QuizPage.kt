package com.nuvio.app.features.games

/** The quiz on the phones. */
internal object QuizPage {
    const val TITLE = "Archi’s Quiz Time"
    val html: String = PhonePage.of(
        title = TITLE, icon = "🎤",
        draw = """let part='people';
// One topic is open at a time, so there is never more on the screen than fits.
const topic=(key,title,now,...inside)=>{const b=el('button',null,'topic'+(part===key?' on':''));b.append(el('span',title),el('small',part===key?'▲':now));b.onclick=()=>{part=part===key?'':key;shown='';draw(cur)};
 if(part!==key)return[b];const d=el('div',null,'inside');d.append(...inside.flat().filter(x=>x!==''));return[b,d]};
const line=(title,text,on,f)=>{const b=el('button',null,'opt'+(on?' on':'')),t=el('span');t.append(el('b',title),el('small',text));b.append(t,el('i'));b.setAttribute('aria-pressed',!!on);b.onclick=f;return b};
const TEAMS=['🟡 Gold','⚪ Weiß','🔴 Rot','🔵 Blau'];
function lead(s){
 const pick=(what,list,now,name)=>row(...list.map(n=>btn(name(n),()=>act(what,n),n===now?'on':'')));
 const flip=(what,on)=>()=>act(what,on?'0':'1');
 const people=s.people.map(([n,a,t,off,own])=>{const r=el('div',null,'man'+(off?' off':''));r.append(el('span',a+' '+n+(own?' 👑':'')));
  if(s.teams)r.append(btn(TEAMS[t],()=>act('team',n)));if(!own)r.append(btn('👑',()=>act('lead',n)),btn('✕',()=>act('remove',n)));return r});
 const levels=['Gemischt','Leicht','Mittel','Schwer'],tones=['Brav','Frech','Gnadenlos','Vernichtend','Asozial','Aus'],again=m.classList.contains('top'),y=scrollY;
 show(el('h1','Du bist Spielleiter 👑'),btn("Los geht's!",()=>act('start'),'main'),
  ...topic('people','Mitspieler',s.people.length+' dabei',...people,el('p','Mit 👑 gibst du die Leitung weiter.'),line('🧛 Alucard spielt mit','Allein ist er immer dabei.',s.bot,flip('bot',s.bot)),el('h3','Teams'),pick('teams',[0,2,3,4],s.teams,n=>n?n+' Teams':'Jeder für sich'),s.teams?btn('🎲 Neu mischen',()=>act('mix')):'',s.teams?el('p','Es zählt der Schnitt der Punkte, also ist jede Größe fair.'):''),
  ...(own=>own.length?topic('mode','Modus',s.chosen.length===1&&own.includes(s.chosen[0])?s.chosen[0]:'Gemischt',row(btn('Alles gemischt',()=>act('category'),s.chosen.length?'':'on'),...own.map(c=>btn(c.replace('Eure','Nur').replace('🎵 Hits','🎵 Nur Hits'),()=>act('only',c),s.chosen.length===1&&s.chosen[0]===c?'on':''))),el('p','Die größten Hits oder eure eigenen Filme.')):[])(s.categories.filter(c=>/^(🎵|🎬)/.test(c))),
  ...topic('length','Runde',s.minutes?s.minutes+' Minuten':s.roundsSet?s.roundsSet+' Fragen':'Nur Finale',el('h3','Wie viele Fragen?'),pick('rounds',[10,15,20,30,0],s.minutes?-1:s.roundsSet,n=>n||'Nur Finale'),el('h3','Oder nach Zeit, mit Bestenliste'),pick('minutes',[10,20,45],s.minutes,n=>n+' Minuten'),el('h3','Zeit pro Frage'),pick('seconds',[10,20,30],s.seconds,n=>n+' s')),
  ...topic('kinds','Spielarten',[s.forms,s.surprises,s.estimates,s.bombs,s.buzzer,s.jokersOn].filter(Boolean).length+' an',line('🧩 Zuordnen und Sortieren','Ohne Zeitdruck.',s.forms,flip('forms',s.forms)),line('🎲 Sonderrunden','Punkteklau, Bombenrunde, Rennen, „Wer von euch?“ und mehr. Wann, weiß keiner.',s.surprises,flip('surprises',s.surprises)),line('🔢 Viele Schätzfragen','Ganze Runden, in denen eine Zahl gesucht ist.',s.estimates,flip('estimates',s.estimates)),line('🃏 Joker','Jeder bekommt zwei, ausgelost.',s.jokersOn,flip('jokers',s.jokersOn)),line('🔴 Buzzer-Runden','Der Schnellste am Handy darf antworten.',s.buzzer,flip('buzzer',s.buzzer)),line('💣 Bombenrunde','Eine eigene Runde zur Halbzeit.',s.bombs,flip('bomb',s.bombs)),el('p','Ein Finale kommt immer, und jedes Mal ein anderes.')),
  ...topic('topics','Fragen',levels[s.level],el('h3','Schwierigkeit'),row(...levels.map((n,i)=>btn(n,()=>act('level',i),i===s.level?'on':''))),el('h3','Kategorien'),row(btn('Alle',()=>act('category'),s.chosen.length?'':'on'),...s.categories.map(c=>btn(c,()=>act('category',c),s.chosen.includes(c)?'on':'')))),
  ...topic('host','Showmaster',tones[s.tone],row(...tones.map((n,i)=>btn(n,()=>act('tone',i),i===s.tone?'on':''))),el('p','Vernichtend und Asozial heißt: Wer falsch liegt, wird vor allen persönlich fertiggemacht.'),...(s.hosts.length&&s.tone<5?[el('h3','Wer führt durch die Show?'),row(...s.hosts.map((n,i)=>btn(n,()=>act('host',i),i===s.host?'on':'')))]:[]),...(s.voices.length&&s.tone<5?[el('h3','Welche Stimme?'),row(...s.voices.map((n,i)=>btn(n,()=>act('voice',i),i===s.voice?'on':'')))]:[])),
  ...topic('rules','So geht’s','',rules(s)),
  btn('Name und Gesicht ändern',()=>{editing=true;join()},'link'),swap(s),btn('Mein Spielerpass',passport,'link'));m.className='top';if(again)scrollTo(0,y)}
let work={round:-1,list:[]};
/* Matching and sorting fill places one after the other, picking switches things on and off. */
function solve(s){
 const places=s.form==='MATCH'?s.side:s.form==='SORT'?s.items.map((x,i)=>i+1+'.'):null;
 const mark=s.round+s.question+s.items.join();if(work.round!==mark)work={round:mark,list:places?places.map(()=>-1):[]};
 if(s.mine.length||work.sent){show(asks(s),el('div','✅','big pop'),el('h1','Fertig!'),el('p','Die anderen haben jetzt noch kurz Zeit.','tip'),duo(hold(),s.leader?stop():''));if(!s.mine.length)sure('solve',{round:s.round,list:work.list.join()});return}
 const buzz=()=>{if(navigator.vibrate)navigator.vibrate(15)};
 const paint=()=>{
  const l=work.list,full=places?!l.includes(-1):l.length===s.need,box=el('div',null,'chips'),left=l.indexOf(-1);
  s.items.forEach((t,n)=>{const on=l.includes(n),b=btn(t,()=>{buzz();if(places){if(on)l[l.indexOf(n)]=-1;else if(left>=0)l[left]=n}else if(on)l.splice(l.indexOf(n),1);else if(!full)l.push(n);paint()},on?'on':'');box.append(b)});
  const rows=places?places.map((t,i)=>{const r=btn('',()=>{if(l[i]>=0){buzz();l[i]=-1;paint()}},'place'+(s.form==='SORT'?' short':'')+(i===left?' next':''));r.append(el('b',t),el('span',l[i]>=0?s.items[l[i]]:i===left?'Tipp unten auf die Antwort':'…'));return r}):[];
  const go=btn('Fertig',()=>{work.sent=true;sure('solve',{round:s.round,list:l.join()});solve(cur)},'main');go.disabled=!full;if(!full)go.classList.add('dim');
  const y=scrollY;show(asks(s),el('p',places?'':l.length+' von '+s.need+' gewählt','gold'),...rows,box,go,duo(hold(),s.leader?stop():''));m.classList.add('top');scrollTo(0,y)};
 paint()}
function steal(s){
 if(s.stage==='SHOW'){if(navigator.vibrate)navigator.vibrate(s.robbed?[200,80,200]:40);say1(el('div',s.robbed?'😱':s.mine?'🦊':'👀','big pop'),el('h1',s.robbed?s.holder+' klaut dir '+s.taken+' Punkte!':s.mine?'+'+s.taken+' Punkte!':s.holder+' bestiehlt '+s.victim),el('p',s.robbed?'Merk dir das Gesicht.':s.mine?s.victim+' schaut gerade gar nicht freundlich.':s.taken+' Punkte sind weg.','tip'));return}
 if(!s.mine){show(el('div','🦊','big pop'),el('h1',s.holder+' darf klauen'),el('p','Schau unschuldig.','tip'),duo(hold(),s.leader?stop():''));return}
 let done=false;const g=el('div',null,'throw');s.buttons.forEach((t,n)=>g.append(btn(t,e=>{if(done)return;done=true;[...g.children].forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));sure('steal',{round:s.round,choice:n})},'c'+n%4)));
 show(el('div','🦊','big pop'),el('h1','Du warst am schnellsten!'),el('p','Wen bestiehlst du?','tip'),g,hold())}
function race(s){
 const n=(s.hits-s.misses)*100;
 if(s.stage==='INTRO')return show(el('div','🏃','big pop'),el('h1','Wahr oder falsch?','gold'),el('p','45 Sekunden, so viele du schaffst. Richtig bringt 100 Punkte, falsch kostet 100.'),el('p','Mach dich bereit …','tip'),hold());
 if(s.stage==='SHOW')return say1(el('div',s.gained>0?'🏁':'🐌','big pop'),el('h1',s.gained>0?'+'+s.gained+' Punkte':'Keine Punkte'),el('p',s.hits+' richtig, '+s.misses+' falsch','tip'),s.table?score(s.table):'');
 if(!s.claim)return show(el('div','😳','big pop'),el('h1','Du hast alle geschafft!'),hold());
 if(s.turn&&navigator.vibrate)navigator.vibrate(s.lastHit?20:[60,40,60]);
 let done=false;const go=v=>()=>{if(done)return;done=true;box.classList.add('gone');sure('sprint',{turn:s.turn,value:v})},box=el('div',null,'race'),a=btn('✘ Falsch',go(0),'c3'),b=btn('✔ Stimmt',go(1),'c2');box.append(a,b);
 show(el('p',s.turn?(s.lastHit?'✅ Richtig!':'❌ Falsch!')+'   Stand: '+Math.max(0,n):'Los!',s.turn&&!s.lastHit?'':'gold'),el('h2',s.topic),el('h1',s.claim,'claim'),box,hold())}
// The same map as on the big screen, drawn from a small file of borders: one finger moves it, two make it bigger, a tap sets the pin.
const lands={};
const atlas=(name,box,use,s)=>{const c=el('canvas',null,'atlas');box.append(c);let Z=1,X=0,Y=0,P=null,G=null;const g=c.getContext('2d'),D=Math.min(2,devicePixelRatio||1);
 const at=(x,y)=>[(x-X)/(G.k*Z),(y-Y)/(G.k*Z)];
 const pin=(x,y,f)=>{const px=x*G.w*G.k*Z+X,py=y*G.h*G.k*Z+Y;g.fillStyle=f;g.strokeStyle='#fff';g.lineWidth=2*D;g.beginPath();g.arc(px,py-16*D,9*D,Math.PI*.85,Math.PI*.15);g.lineTo(px,py);g.closePath();g.fill();g.stroke();g.fillStyle='#fff';g.beginPath();g.arc(px,py-16*D,3.2*D,0,7);g.fill();return[px,py]};
 const paint=()=>{if(!G||!c.isConnected)return;g.setTransform(1,0,0,1,0,0);g.fillStyle='#10304c';g.fillRect(0,0,c.width,c.height);g.setTransform(G.k*Z,0,0,G.k*Z,X,Y);g.fillStyle='#3f6b56';g.fill(G.p);g.strokeStyle='#9ad3b4';g.lineWidth=D/(G.k*Z);g.stroke(G.p);g.setTransform(1,0,0,1,0,0);
  if(s&&s.stage==='SHOW'){const t=pin(s.spotX,s.spotY,'#ff5d5d');if(s.pin>=0){const o=pin((Math.floor(s.pin/1e4)+.5)/1e4,(s.pin%1e4+.5)/1e4,'#ffc857');g.strokeStyle='#fff';g.setLineDash([6*D,6*D]);g.beginPath();g.moveTo(...o);g.lineTo(...t);g.stroke();g.setLineDash([])}}
  else if(P)pin(P[0],P[1],'#ffc857')};
 const keep=()=>{Z=Math.max(1,Math.min(9,Z));const w=G.w*G.k*Z,h=G.h*G.k*Z;X=w<c.width?(c.width-w)/2:Math.min(0,Math.max(c.width-w,X));Y=h<c.height?(c.height-h)/2:Math.min(0,Math.max(c.height-h,Y));paint()};
 const zoom=(f,x=c.width/2,y=c.height/2)=>{const z=Math.max(1,Math.min(9,Z*f));X=x-(x-X)*z/Z;Y=y-(y-Y)*z/Z;Z=z;keep()};
 const start=t=>{const r=t.split('\n'),[w,h]=r[0].split(' ').map(Number),p=new Path2D(r.slice(1).filter(Boolean).map(l=>{const v=l.split(' ');return'M'+v[0]+' '+v[1]+'l'+v.slice(2).join(' ')+'z'}).join(''));
  const W=box.clientWidth||320,H=Math.min(W*h/w*(w>h*1.5?1.5:1),innerHeight*.52);c.style.height=H+'px';c.width=W*D;c.height=H*D;G={w,h,p,k:Math.min(c.width/w,c.height/h)};if(w>h*1.5)Z=c.height/(h*G.k);keep();
  if(s&&s.stage==='SHOW'&&w>h*1.5){X=c.width/2-s.spotX*w*G.k*Z;keep()}};
 (lands[name]?Promise.resolve(lands[name]):fetch(base+'/karte/'+name).then(r=>{if(!r.ok)throw 0;return r.text()}).then(t=>lands[name]=t)).then(start).catch(()=>setTimeout(()=>{if(c.isConnected){c.remove();atlas(name,box,use,s)}},600));
 const F=new Map();let moved=0,far=0;const pt=e=>{const b=c.getBoundingClientRect();return[(e.clientX-b.left)*D,(e.clientY-b.top)*D]};
 c.onpointerdown=e=>{try{c.setPointerCapture(e.pointerId)}catch(x){}F.set(e.pointerId,pt(e));if(F.size===1)moved=0;else{moved=99;const[a,b]=[...F.values()];far=Math.hypot(a[0]-b[0],a[1]-b[1])}};
 c.onpointermove=e=>{if(!F.has(e.pointerId)||!G)return;const o=F.get(e.pointerId),n=pt(e);F.set(e.pointerId,n);if(F.size===1){moved+=Math.hypot(n[0]-o[0],n[1]-o[1]);if(moved>9*D){X+=n[0]-o[0];Y+=n[1]-o[1];keep()}}else{const[a,b]=[...F.values()],d=Math.hypot(a[0]-b[0],a[1]-b[1]);if(far>0)zoom(d/far,(a[0]+b[0])/2,(a[1]+b[1])/2);far=d}};
 c.onpointerup=c.onpointercancel=e=>{const tap=e.type==='pointerup'&&F.size===1&&moved<=9*D&&G;F.delete(e.pointerId);far=0;if(!tap||!use)return;const[x,y]=at(...pt(e));if(x<0||y<0||x>=G.w||y>=G.h)return;P=[x/G.w,y/G.h];if(navigator.vibrate)navigator.vibrate(15);paint();use(Math.min(9999,Math.floor(P[0]*1e4))*1e4+Math.min(9999,Math.floor(P[1]*1e4)))};
 return zoom};
function pinning(s){
 if(s.pick!==-9)return show(el('div','📍','big pop'),el('h1','Pin gesetzt!'),el('p','Gleich zeigt die Karte, wer am nächsten dran ist.','tip'),duo(hold(),s.leader?stop():''));
 let at=-1;const go=btn('Erst auf die Karte tippen',()=>{if(at<0)return;go.disabled=true;sure('show',{step:s.turn,value:at})},'main dim'),b=el('div',null,'map');
 const near=el('div',null,'near');show(el('p','Ort '+s.turn+' von '+s.steps+' · '+s.category),el('h1',s.question,'gold'),b,go);b.append(near);
 const zoom=atlas(s.map,b,p=>{at=p;go.textContent='Hier ist es!';go.classList.remove('dim')},s);near.append(btn('+',()=>zoom(1.7)),btn('−',()=>zoom(.6)))}
let fogRun=0;
const fog=(e,text)=>{const my=++fogRun,t=()=>{if(my!==fogRun||!e.isConnected&&t.n++>3)return;const p=Math.min(1,(1-Math.max(0,endAt-performance.now())/total)/.7);e.textContent=[...text].map((c,i)=>c===' '||(i*37+11)%100<p*100?c:'•').join('');if(p<1)setTimeout(t,120)};t.n=0;t()};
function finale(s){
 const n=x=>(x<0?'−':'+')+Math.abs(x),end=()=>duo(hold(),s.leader?stop():'');
 if(s.stage==='INTRO')return say1(el('p',s.final?'Das Finale':'Zwischendurch'),el('h1',s.finaleTitle,'gold pop'),rules(s));
 if(s.stage==='DONE')return say1(el('div',s.gain>0?'💰':s.gain<0?'🦇':'🤷','big pop'),el('h1',s.gain?n(s.gain)+' Punkte im Finale':'Außer Spesen nichts gewesen'),s.table?score(s.table):'',el('p','Gleich kommt die Siegerehrung.','tip'));
 if(s.map&&s.stage==='SHOW'){if(navigator.vibrate)navigator.vibrate(s.mark>700?[40,60,40]:40);const b=el('div',null,'map');atlas(s.map,b,false,s);return say1(el('h1',s.away<0?'Kein Pin gesetzt':s.away<15?'🎯 Volltreffer!':s.away.toLocaleString('de')+' km daneben','gold pop'),el('p',s.mark?n(s.mark)+' Punkte':'Diesmal keine Punkte','tip'),b,el('p',s.found),info(s))}
 if(s.show==='CUP'&&s.stage==='SHOW')return say1(el('p','🏆 '+s.leg,'gold'),el('div',s.champion?'🏆':s.mark>0?'🎉':'😬','big pop'),el('h1',s.champion?'Du gewinnst das Turnier!':s.mark?n(s.mark)+' Punkte':s.plays?'Leider nicht':'Daneben'),s.took>0&&s.mark>0?el('p','⚡ '+secs(s.took),'gold'):'',el('p',s.found,'tip'));
 if(s.stage==='SHOW'){if(navigator.vibrate)navigator.vibrate(s.mark<0?[200,60,300]:40);return say1(s.box?el('h1',s.box,'gold pop'):el('div',s.mark>0?'🎉':(s.show==='HIGHER'||s.show==='LAST')&&!s.alive?'👋':s.show==='HIDE'?(s.alive?'🕯️':'👻'):s.mark<0?'😬':'🤷','big pop'),s.mark?el('h1',n(s.mark)+' Punkte'):'',el('p',s.found,'tip'),s.show==='HIDE'?el('p',s.alive?'Deine Kerzen: '+'🕯️'.repeat(s.candles):'Du bist ein Geist.','gold'):'')}
 if(s.show==='BOXES'&&s.stage==='PLAY'&&!s.crown)return show(el('div','🎁','big pop'),el('h1',s.chooser+' wusste es zuerst'),el('p',s.found),el('p','Drück die Daumen. Oder das Gegenteil.','tip'),end());
 if(s.map&&s.stage==='PLAY')return pinning(s);
 const cup=s.leg?el('p','🏆 '+s.leg,'gold'):'';
 if(s.show==='CUP'&&s.stage==='BET'&&s.plays)return show(cup,el('div','🥁','big pop'),el('h1','Du stehst im Finale!'),el('p','Gegen '+s.rivals+'. Die anderen tippen gerade, wer gewinnt.','tip'),end());
 if(s.pick!==-9&&s.show!=='HIDE'&&s.stage==='PLAY'&&s.show!=='BOXES')return show(cup,el('div',secs(s.took),'big gold pop'),el('h1',s.took<1500?'Blitzschnell!':s.took<4000?'Flott getippt!':'Ist notiert'),el('p','Gleich siehst du, ob es stimmt.','tip'),end());
 if(s.pick!==-9)return show(el('div','🤫','big pop'),el('h1','Ist notiert'),el('p','Verrat es niemandem! Die anderen überlegen noch.','tip'),end());
 if(s.show==='HIGHER'&&!s.alive)return show(el('div','🍿','big'),el('h1','Du bist raus'),el('p','Schau zu, wie die anderen auch noch danebenliegen.','tip'),end());
 let done=false;const g=el('div',null,s.show==='BOXES'&&s.stage==='PLAY'?'g boxes':s.show==='BET'&&s.stage==='PLAY'||s.show==='LAST'||s.show==='CUP'&&s.stage==='PLAY'||s.show==='CROWN'||s.show==='BOXES'?'g':'throw');
 s.buttons.forEach((t,k)=>g.append(btn(t,()=>{if(done)return;done=true;[...g.children].forEach((x,i)=>x.classList.add(i===k?'pick':'dim'));sure('show',{step:s.turn,value:k})},'c'+k%4)));
 if(s.show==='HIDE')show(el('p',s.alive?'🕯️'.repeat(s.candles):'👻'),el('h1',s.alive?'Wo versteckst du dich?':'Du bist ein Geist. Wohin schickst du Alucard?'),g,end());
 else if(s.show==='HIGHER')show(el('p',s.category),el('p',s.question,'q'),g,end());
 else if(s.show==='CUP'&&s.stage==='BET')show(el('p','🏆 Das Finale','gold'),el('h1','Wer gewinnt?'),el('p','Richtig getippt bringt dir 400 Punkte.','tip'),g,end());
 else if(s.show==='CUP')show(cup,el('p',s.plays?'Du spielst gegen '+s.rivals+'!':'Du rätst mit: 100 Punkte für die richtige Antwort.','tip'),el('p',s.question,'q'),g,end());
 else if(s.show==='LAST')show(el('p',s.alive?'🪦 Falsch heißt raus!':'👻 Du bist raus. Rate mit und hol dir Punkte!','gold'),el('p',s.question,'q'),g,end());
 else if(s.show==='BOXES'&&s.stage==='BET')show(el('p','Frage '+s.turn+' von '+s.steps+' · Der Schnellste öffnet eine Kiste','gold'),el('p',s.question,'q'),g,end());
 else if(s.show==='BOXES'){if(navigator.vibrate)navigator.vibrate(80);show(el('div','🎁','big pop'),el('h1','Du warst der Erste! Welche Kiste?'),g,end())}
 else if(s.show==='CROWN')show(el('p',(s.crown?'👑 Du trägst die Krone! ':'👑 '+(s.chooser||'Noch keiner')+' · ')+'Frage '+s.turn+' von '+s.steps,'gold'),el('p',s.question,'q'),g,end());
 else if(s.stage==='BET')show(el('p','Frage '+s.turn+' von '+s.steps),el('h1',s.category,'gold pop'),el('p','Wie viel setzt du?','tip'),g,end());
 else show(el('p','Dein Einsatz: '+s.bet,'gold'),el('p',s.question,'q'),g,end())}
const LOOK=()=>handy?'':'👀 Schau auf den großen Bildschirm!',secs=t=>(t/1000).toFixed(t<9950?2:1).replace('.',',')+' s',fast=t=>'⚡ '+secs(t)+(t<1500?' Blitzschnell!':t<4000?' Flott!':t<9000?' Notiert.':' Gut überlegt.'),
 SENT=s=>s&&s.took>0?fast(s.took):handy?'✅ Antwort ist drin.':'✅ Antwort ist drin. Schau auf den großen Bildschirm!';
const took=()=>Math.max(0,Math.round(total-Math.max(0,endAt-performance.now()))),asks=s=>s.question?el('p',s.question,'q'):'';
const say1=(...n)=>show(...n,skip('Überspringen'),duo(hold(),cur.leader?stop():''));
function buzzer(s){
 const head=el('p','Buzzer-Frage '+s.step+' von '+s.steps,'gold'),end=()=>duo(hold(),s.leader?stop():'');
 if(s.stage==='SHOW'){if(navigator.vibrate&&s.mine)navigator.vibrate(s.hit>0?[40,60,40]:[200,80,200]);return say1(el('div',s.holder?s.hit>0?'🎉':'😬':'🤷','big pop'),el('h1',s.mine?(s.hit>0?'Richtig! +'+s.hit:'Leider falsch'+(s.hit<0?' −'+-s.hit:'')):s.holder&&s.hit>0?s.holder+' wusste es!':'Keiner wusste es'),el('p','Richtig war: '+s.solution,'tip'))}
 if(s.stage==='ANSWER'&&s.mine){if(navigator.vibrate)navigator.vibrate(80);let done=false;const g=el('div',null,'g'),since=performance.now();g.style.opacity=.3;setTimeout(()=>{g.style.transition='opacity .15s';g.style.opacity=1},750);
  // The finger that hit the buzzer still lies there: it must not choose an answer.
  s.buttons.forEach((t,n)=>g.append(btn(t,()=>{if(done||performance.now()-since<750)return;done=true;[...g.children].forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));sure('buzzed',{turn:s.turn,choice:n})},'c'+n%4)));return show(head,el('h1','Du warst zuerst!'),el('p',s.question,'q'),g,end())}
 if(s.locked)return show(head,el('div','🔒','big'),el('h1',s.early?'Zu früh gedrückt!':'Falsch! Gesperrt'),el('p',s.early?'Erst wenn es grün wird. Diese Frage schaust du zu.':'Bei der nächsten Frage bist du wieder dabei.','tip'),end());
 if(s.stage==='ANSWER')return show(head,el('div','✋','big pop'),el('h1',s.holder+' war schneller'),el('p','Bleib bereit: Ist es falsch, darfst du wieder buzzern!','tip'),end());
 const b=el('button','BUZZER','buzz'),hint=el('p','','tip');
 // Red: read first. The finger from the last question does not count.
 if(s.stage==='READ'){const since=performance.now();b.classList.add('red');b.textContent='WARTE';hint.textContent='Erst lesen! Wer vor Grün drückt, ist gesperrt.';b.onpointerdown=()=>{if(b.disabled||performance.now()-since<900)return;b.disabled=true;if(navigator.vibrate)navigator.vibrate([200,80,200]);post('buzz',{id,step:s.step}).catch(()=>{b.disabled=false})};return show(head,el('p',s.question,'q'),hint,b,end())}
 if(s.wait>0){b.disabled=true;b.classList.add('red');b.textContent='KURZ WARTEN';hint.textContent='Du warst schon öfter dran. Die anderen haben einen kleinen Vorsprung.';setTimeout(()=>{b.disabled=false;b.classList.remove('red');b.textContent='BUZZER';hint.textContent='Jetzt!';if(navigator.vibrate)navigator.vibrate(40)},s.wait+40)}else if(navigator.vibrate)navigator.vibrate(40);
 b.onpointerdown=()=>{if(b.disabled)return;b.disabled=true;if(navigator.vibrate)navigator.vibrate(60);post('buzz',{id,step:s.step}).then(r=>{if(!r.ok)b.disabled=false}).catch(()=>{b.disabled=false})};
 b.onkeydown=e=>{if(e.key==='Enter'||e.key===' ')b.onpointerdown()};show(head,el('p',s.question,'q'),hint,b,end())}
const QUIPS=['Ich bin heute so explosiv!','Nicht schütteln!','Mir ist warm …','Schnell, ich muss niesen!','Wirf mich. Irgendwohin.','Ich habe einen kurzen Faden.','Kitzel mich nicht!','Tick, tack, tick, tack …','Ich mag dich. Leider.','Gleich knallt es!'];
const her=s=>{const b=el('div',null,'her'+(s.mood==='Die Goldene'?' gold1':s.mood==='Die Fette'?' fat':''));b.style.setProperty('--rush',Math.max(.22,.75-.05*(s.passes||0))+'s');b.append(el('i',null,'fuse'),el('i',null,'eye'),el('i',null,'eye r'),el('i',null,'mouth'));return b};
function bomb(s){
 if(s.stage==='INTRO'){show(her(s),el('h1',s.mood,'gold'),el('p',s.moodText),el('p','Aufgabe lösen, und sie fliegt weiter. Zu wem? Zufall!'),el('p',s.mine?'Du fängst an!':s.holder+' fängt an.','tip'),hold());return}
 if(s.stage==='BOOM'){if(navigator.vibrate)navigator.vibrate(s.mine?[300,80,500]:80);if(s.mine)document.body.classList.add('quake'),setTimeout(()=>document.body.classList.remove('quake'),900);show(el('div',s.mine?'💥':'😎','big pop'),el('h1',s.mine?'Bumm! '+(s.lost?'−'+s.lost+' Punkte':'Zum Glück hattest du nichts zu verlieren.'):'Überlebt! +'+s.gained),el('p',s.mine?'Das Hemd kannst du wegwerfen.':s.holder+' hat es erwischt.','tip'),hold());return}
 if(!s.mine){show(el('div','😅','big'),el('h1',s.holder+' hat sie'),el('p',s.passes>4?'Sie wird schon ganz rot …':'Mach dich bereit, gleich kann sie bei dir landen!','tip'),duo(hold(),s.leader?stop():''));return}
 if(navigator.vibrate)navigator.vibrate(60);
 const g=el('div',null,'throw'),tip=el('p',s.wait?'Falsch! Kurz warten …':'„'+QUIPS[s.turn%QUIPS.length]+'“','bomb');let done=false;
 const list=s.buttons.map((t,n)=>{const b=el('button',t,'c'+n%4);b.onclick=()=>{if(done)return;done=true;list.forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));sure('hot',{turn:s.turn,choice:n})};return b});
 if(s.wait){list.forEach(b=>b.disabled=true);setTimeout(()=>{list.forEach(b=>b.disabled=false);tip.textContent='Nächster Versuch!'},s.wait+60)}
 g.append(...list);show(her(s),tip,el('h1',s.task),g)}
function castle(s){
 const n=x=>(x<0?'−':'+')+Math.abs(x);
 if(s.stage==='INTRO')say1(el('div','🏰','big pop'),el('h1','Das Finale: Alucards Schloss','gold'),rules(s));
 else if(s.stage==='DONE')say1(el('div',s.gain>0?'💰':s.gain<0?'🦇':'🚪','big pop'),el('h1',s.gain?n(s.gain)+' Punkte im Schloss':'Mit leeren Händen'),el('p',s.found),s.table?score(s.table):'',el('p','Gleich kommt die Siegerehrung.','tip'));
 else if(s.stage==='SHOW'){if(navigator.vibrate)navigator.vibrate(s.icon==='🧛'?[200,60,400]:40);say1(el('div',s.icon,'big pop'),el('h1','Raum '+s.room),el('p',s.found,'tip'),el('p',s.inside?'Deine Beute: '+s.loot+' Punkte':'Du bist draußen.','gold'))}
 else if(!s.inside)show(el('div','🚪','big'),el('h1','Du bist draußen'),el('p',s.icon==='🧛'?'Alucard hat dich erwischt.':'Deine Punkte sind in Sicherheit. Die anderen überlegen noch.','tip'),duo(hold(),s.leader?stop():''));
 else if(s.deeper>=0)show(el('div',s.deeper?'🕯️':'🚪','big pop'),el('h1',s.deeper?'Du gehst tiefer hinein':'Du gehst raus'),el('p','Verrat es niemandem! Die anderen überlegen noch.','tip'),hold());
 else{let done=false;const go=v=>()=>{if(done)return;done=true;sure('castle',{room:s.room,go:v})};
  show(el('p','Deine Beute'),el('div',s.loot,'big gold pop'),el('p','Im nächsten Raum liegen '+s.worth+' Punkte. Oder Alucard wacht auf …','tip'),btn('🕯️ Tiefer hinein',go(1),'deeper'),btn('🚪 Raus mit der Beute',go(0),'main'),hold())}}
function guess(s){
 const i=el('input'),tip=el('p',s.choice>=0?SENT():LOOK(),'tip'),b=btn('Schätzen',()=>{const n=i.value.replace(/\D/g,'');if(!n||picked>=0)return i.focus();picked=1;pend={round:s.round,number:n,took:took()};i.disabled=b.disabled=true;tip.textContent=SENT();i.blur();send()},'main');
 picked=s.choice>=0?1:pend&&pend.round===s.round?1:-1;i.inputMode='numeric';i.maxLength=9;i.placeholder=s.unit==='Jahr'?'Jahreszahl':'Zahl in '+s.unit;i.autocomplete='off';i.onkeydown=e=>{if(e.key==='Enter')b.click()};
 if(picked>=0){i.value=s.guess||pend?.number||'';i.disabled=b.disabled=true;tip.textContent=SENT()}
 show(asks(s),tip,el('h2',s.unit==='Jahr'?'Gesucht ist ein Jahr':'Antwort in: '+s.unit,'gold'),i,b,duo(hold(),s.leader?stop():''));if(picked<0)i.focus()}
const rules=s=>{const r=el('div',null,'rules');r.append(el('h3','So geht’s'),...(s.rules||[]).map(t=>el('p',t)));return r};
// Somebody is getting on your nerves. It lasts for a few seconds and never touches the answer itself.
let pest='';const NAG=['Bist du dir sicher?','Ich würde ja was anderes nehmen …','Die Oma wüsste das!','Tick, tack!','Das ist eine Fangfrage. Oder?','Hast du den Herd ausgemacht?','B! Es ist immer B!','Alle anderen sind schon fertig.','Schwitzt du?','Nimm die Brille!'];
const prank=(s,g)=>{const k=s.round+s.prank;if(!s.prank||picked>=0||pest===k)return;pest=k;if(navigator.vibrate)navigator.vibrate([80,40,80,40,160]);
 const end=performance.now()+(s.prank==='GUM'?4000:7000),still=()=>cur&&cur.round===s.round&&cur.phase==='QUESTION'&&picked<0&&performance.now()<end&&g.isConnected;
 const say=el('div',s.prankBy,'pest pop');document.body.append(say);setTimeout(()=>say.remove(),2600);
 const off=()=>{g.classList.remove('fogged','ants','gum');m.classList.remove('flip');[...g.children].forEach(b=>{b.style.order='';b.style.transform=''})};
 if(s.prank==='FOG')g.classList.add('fogged');if(s.prank==='ANTS')g.classList.add('ants');if(s.prank==='GUM')g.classList.add('gum');if(s.prank==='FLIP')m.classList.add('flip');
 const t=setInterval(()=>{if(!still()){clearInterval(t);return off()}
  if(s.prank==='MIX'){const o=[0,1,2,3].sort(()=>Math.random()-.5);[...g.children].forEach((b,i)=>b.style.order=o[i])}
  if(s.prank==='ANTS')[...g.children].forEach(b=>b.style.transform='translate('+(Math.random()*36-18)+'px,'+(Math.random()*24-12)+'px) rotate('+(Math.random()*16-8)+'deg)');
  if(s.prank==='BABBLE'){const b=el('div',NAG[Math.random()*NAG.length|0],'nag pop');b.style.left=6+Math.random()*34+'%';b.style.top=18+Math.random()*58+'%';document.body.append(b);setTimeout(()=>b.remove(),1100)}},s.prank==='MIX'?1100:s.prank==='BABBLE'?650:450)};
function ask(s){
 const g=el('div',null,'g'+(s.choices.some(t=>t.length>20)?' long':'')),tip=el('p',s.choice>=0?SENT(s):LOOK(),'tip');picked=s.choice>=0?s.choice:pend&&pend.round===s.round?pend.choice:-1;if(picked>=0)tip.textContent=SENT(s);
 s.choices.forEach((t,n)=>{const b=el('button',t,'c'+n);if(picked>=0)b.classList.add(picked===n?'pick':'dim');
  let at;b.onpointerdown=()=>{at=took()};
  b.onclick=()=>{if(picked>=0)return;const t=at??took();picked=n;tip.textContent=fast(t);[...g.children].forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));if(navigator.vibrate)navigator.vibrate(20);
   pend={round:s.round,choice:n,took:t};send()};g.append(b)});
 if(s.choice===8)tip.textContent='🚫 Bei dieser Frage setzt du aus.';
 if(s.hidden&&s.hidden.length){s.hidden.forEach(n=>{const b=g.children[n];b.disabled=true;b.classList.add('dim')});if(picked<0&&s.joked.includes('Chance'))tip.textContent='🍀 Falsch! Du hast noch einen Versuch.'}
 if(s.spied)s.spied.forEach((t,n)=>{if(t)g.children[n].append(el('small',' 👀 '+t))});
 const jokers=el('div',null,'jokers'),own=()=>jokers.replaceChildren(el('h3','Deine Joker'),el('p','Antippen, bevor du antwortest.'),...s.jokers.map(j=>{const b=btn('',()=>{if(picked>=0)return;const play=t=>{jokers.replaceChildren(el('h3','Joker läuft'),el('p',j[1]+(t?': '+t:''),'gold'),el('p',j[2]));post('joker',{id,round:s.round,joker:j[0],target:t||''}).catch(()=>{jokers.replaceChildren(el('p','Zu spät oder schon geantwortet.','tip'));setTimeout(own,1200)})};
  if(j[3])jokers.replaceChildren(el('h3',j[1]),el('p','Gegen wen?'),...s.others.map(n=>btn(n,()=>play(n),'whom')),btn('Doch nicht',own,'link'));else play()},'joker'+(/FOG|FLIP|MIX|GUM|ANTS|BABBLE/.test(j[0])?' evil':''));b.append(el('b',j[1]),el('small',j[2]));return b}));
 if(s.joking&&s.jokers&&s.jokers.length&&picked<0)jokers.classList.add('lit');
 if(s.joked)jokers.append(el('p','Dein Joker läuft: '+s.joked,'gold'));else if(s.joking&&s.jokers&&s.jokers.length&&picked<0)own();
 const q=asks(s);if(q&&s.kind==='FOG')fog(q,s.question);
 // Nobody has to gamble.
 const no=s.kind==='RISK'||s.kind==='ALLIN'?btn(picked===9?'Gekniffen 🐔':'🐔 Lieber kneifen',()=>{if(picked>=0)return;picked=9;tip.textContent='Gekniffen. Sicher ist sicher.';[...g.children].forEach(x=>x.classList.add('dim'));pend={round:s.round,choice:9,took:took()};send()},'deeper'):'';
 show(s.fate?el('p',s.fate,'fate'):'',q,s.special?el('p',s.special,'gold'):'',tip,g,no,jokers.children.length?jokers:'',duo(hold(),s.leader?stop():''));prank(s,g)}
// The answer goes out again until the game has it: a short hiccup must not cost anyone the points.
const send=(n=0)=>{const p=pend;if(p&&cur&&cur.phase==='QUESTION'&&cur.round===p.round)post('number' in p?'guess':'answer',{id,...p}).catch(()=>{if(pend===p&&n<20)setTimeout(()=>send(n+1),150)})};
const sheet=(rows)=>{const l=el('div',null,'marks');rows.forEach(([t,k,x])=>{const r=el('div',null,k);r.append(el('b',k==='ok'?'✓':k==='no'?'✗':''),el('span',t),x?el('small',x):'');l.append(r)});return l};
// The four answers again: green is right, red is what somebody took by mistake.
const solved=(t,more)=>{const r=el('div',null,'solved pop');r.append(el('small','Richtig ist'),el('b',t));if(more)r.append(el('small',more));return r};
// A little to learn, when there is something worth knowing about it.
const info=s=>{if(!s.info)return '';const r=el('div',null,'rules');r.append(el('h3','💡 Gut zu wissen'),el('p',s.info),s.source?el('small',s.source,'src'):'');return r};
const answers=s=>sheet(s.choices.map((t,n)=>[t,n===s.right?'ok':n===s.choice?'no':'',n===s.choice?'deine Antwort':'']));
function compared(s){
 const own=s.mine||[],named=i=>s.items[own[i]]??'nichts';
 if(s.form==='MATCH')return sheet(s.solved.map((t,i)=>{const ok=t===s.side[i]+' → '+named(i);return[t,own.length?ok?'ok':'no':'',ok||!own.length?'':'du: '+named(i)]}));
 if(s.form==='SORT')return sheet(s.solved.map((t,i)=>{const ok=t===i+1+'. '+named(i);return[t,own.length?ok?'ok':'no':'',ok||!own.length?'':'du: '+named(i)]}));
 const mine=own.map(n=>s.items[n]);return sheet([...s.solved.map(t=>[t,mine.includes(t)?'ok':'',mine.includes(t)?'':'hat gefehlt']),...mine.filter(t=>!s.solved.includes(t)).map(t=>[t,'no','war falsch'])])}
function draw(s){
 if(s.faces)faces=s.faces;if(s.known&&!name)name=s.name;
 // The round started while somebody was still changing the name.
 if(s.known&&s.phase!=='LOBBY'&&s.phase!=='END')editing=false;
 if(editing)return;
 if(!s.known){
  // Known from before: straight in again, unless the host took this phone out.
  if(name&&!asked&&!s.removed){asked=true;enter(name).then(()=>{shown='';tick()}).catch(e=>{if(e&&e.pin)unlock(name,avatar,e.pin);else asked=false});return}
  const gone=s.paused?s.missing:[],k='join'+gone+JSON.stringify(s.profiles||[]);
  if(shown!==k){shown=k;who.textContent=GAME;pts.textContent='';bar.style.visibility='hidden';join(gone,s.profiles)}return}
 if(s.phase==='LOBBY'||s.phase==='END'||pend&&s.hidden&&s.hidden.includes(pend.choice))pend=null;
 if(s.phase==='QUESTION'&&!s.paused&&s.choice<0&&pend&&pend.round===s.round)send();
 asked=false;if(s.avatar!==avatar){avatar=s.avatar;save('avatar',avatar)}
 named(who,s.avatar,s.name+(s.teams?' · '+s.teamName:''));pts.textContent=s.phase==='LOBBY'?'':s.score+' Punkte ▾';points(s);
 endAt=performance.now()+s.left;total=s.total;hot=s.phase==='QUESTION'&&!s.relaxed||s.stage==='RUN'&&s.phase==='SPRINT'||s.phase==='BUZZ'&&s.stage!=='SHOW'||s.stage==='CHOOSE'||s.stage==='BET'||s.stage==='PLAY';bar.style.visibility=hot?'visible':'hidden';
 if(s.paused){hot=false;bar.style.visibility='hidden'}
 const key=s.phase+s.round+[s.stage,s.turn,s.room,s.deeper,s.pick]+!!s.paused+!!s.leader+(s.paused?s.missing+'/'+s.goesOn+s.pausedBy:'')+(s.people?JSON.stringify([s.host,s.voice,s.voices,s.people,s.teams,s.roundsSet,s.minutes,s.estimates,s.bombs,s.buzzer,s.jokersOn,s.forms,s.surprises,s.bot,s.seconds,s.level,s.tone,s.chosen]):'')+(s.phase==='LOBBY'?s.leadName+s.rules:'')+(s.phase==='QUESTION'?JSON.stringify([s.joked,s.hidden,s.spied,s.choice===8,s.prank]):'')+(s.phase==='EXPLAIN'?s.title+s.okay+s.unclear:'')+(s.phase==='BUZZ'?s.step+'/'+s.locked:'');if(key===shown)return;shown=key;may='';
 if(s.paused){const names=s.missing.join(', ');if(s.goesOn)show(el('div',s.goesOn,'big gold pop'),el('h1','Gleich geht es weiter'),el('p',LOOK(),'tip'));else show(el('div','⏸️','big pop'),el('h1','Pause'),
  el('p',names?'Wir warten auf '+names+'. Sobald alle zurück sind, geht es weiter.':s.stopped?'Du hast angehalten.':s.pausedBy?s.pausedBy+' hat angehalten.':'Das Spiel wurde angehalten.'),
  s.leader||s.stopped?btn(names?'Ohne '+names+' weitermachen':'Weiter',()=>act('resume'),'main'):'',s.leader?stop():'',quit())}
 else if(s.phase==='LOBBY'&&s.leader)lead(s);
 else if(s.phase==='LOBBY'){const c=el('button','Name und Gesicht ändern','link');c.onclick=()=>{editing=true;join()};show(pic(s.avatar,'big pop'),el('h1','Du bist dabei, '+s.name+'!'),el('p',GAME,'gold'),s.record?el('p',s.record,'tip'):'',el('p','Gleich geht es los. Spielleiter ist '+s.leadName+'.'),rules(s),c,btn('Mein Spielerpass',passport,'link'))}
 else if(s.phase==='READY')show(el('p','Frage '+(s.round+1)+(s.rounds?' von '+s.rounds:s.minutesLeft>0?' · noch '+s.minutesLeft+(s.minutesLeft===1?' Minute':' Minuten'):'')),el('h1',s.category,'gold pop'),s.fate?el('p',s.fate,'fate pop'):'',s.special?el('p',s.special,'gold pop'):'',s.form?el('h1',s.formTitle):'',el('p',s.form?s.how+' Ohne Zeitdruck!':s.double?'Letzte Frage: Sie zählt doppelt!':'Mach dich bereit …'),el('p',LOOK(),'tip'),!s.form&&!s.special&&!s.estimate&&s.jokers&&s.jokers.length?el('p','🃏 Du hast noch '+(s.jokers.length===1?'einen Joker: ':s.jokers.length+' Joker: ')+s.jokers.map(j=>j[1]).join(' und '),'gold'):'');
 else if(s.phase==='QUESTION')s.form?solve(s):s.estimate?guess(s):ask(s);
 else if(s.phase==='EXPLAIN'&&s.brief){if(navigator.vibrate)navigator.vibrate([60,60,60]);show(el('p','Neues Spiel'),el('h1',s.title,'gold pop'),...(s.rules||[]).map(t=>el('p',t)),el('p','Gleich geht es los …','tip'))}
 else if(s.phase==='EXPLAIN'){const go=btn(s.pause?'👍 Weiter':'👍 Verstanden',()=>{go.disabled=true;go.classList.add('dim');sure('okay',{})},'main');show(s.pause?'':el('p','Neues Spiel'),el('h1',s.title,'gold'),rules(s),...(s.jokers&&s.jokers.length&&s.title.includes('Joker')?[el('h1','🎉 Das bekommst du!','pop'),...s.jokers.map(j=>{const c=el('div',null,'card pop');c.append(el('h2',j[1]),el('p',j[2]));return c})]:[]),s.okay?el('p',s.unclear.length?'✅ Warten auf '+s.unclear.join(', '):'✅ Gleich geht es los','tip'):go,s.okay?skip('Nicht warten'):'',hold())}
 else if(s.phase==='BUZZ')buzzer(s);
 else if(s.phase==='BOMB')bomb(s);
 else if(s.phase==='STEAL')steal(s);
 else if(s.phase==='SPRINT')race(s);
 else if(s.phase==='SIDE')finale(s);
 else if(s.phase==='FINALE')s.show?finale(s):castle(s);
 else if(s.phase==='REVEAL'&&s.form){const ok=s.choice===0,l=compared(s);if(navigator.vibrate)navigator.vibrate(ok?[40,60,40]:60);
  show(el('div',ok?'🎉':s.gained?'👍':'😬','big pop'),el('h1',s.choice<0?'Nicht fertig geworden':ok?'Alles richtig! +'+s.gained:s.gained?'Teilweise richtig: +'+s.gained:'Leider nichts'),l,s.remark?el('p',s.remark,'say pop'):'',s.table?score(s.table.filter((r,i)=>i<16||r[3])):'',el('p',s.next,'tip'),skip('Überspringen'))}
 else if(s.phase==='REVEAL'&&['POLL','STAGE','MINORITY'].includes(s.kind)){const ok=s.gained>0;if(navigator.vibrate)navigator.vibrate(ok?[40,60,40]:60);show(el('div',ok?'🙌':'🤷','big pop'),el('h1',ok?(s.kind==='MINORITY'?'Einzigartig! +':s.kind==='STAGE'?'Applaus! +':'Mit der Mehrheit! +')+s.gained:s.choice<0?'Enthalten':s.kind==='MINORITY'?'Das wollten zu viele':'Ganz allein mit der Meinung'),el('p',(s.kind==='MINORITY'?'Am seltensten: ':'Die meisten sagen: ')+s.choices[s.right],'tip'),s.table?score(s.table.filter((r,i)=>i<16||r[3])):'',el('p',s.next),skip('Überspringen'))}
 else if(s.phase==='REVEAL'){const ok=s.choice===s.right;if(navigator.vibrate)navigator.vibrate(ok?[40,60,40]:120);show(el('div',ok?'🎉':(s.choice===8?'🚫':s.choice<0?'⏰':s.choice===9?'🐔':'😬'),'big pop'),el('h1',s.estimate&&s.choice>=0?(ok?'Am nächsten dran! +':'Geschätzt: +')+s.gained:ok?(s.gained>0?'Richtig! +'+s.gained:s.gained<0?'Richtig, aber zu langsam! −'+-s.gained:'Richtig, aber nicht als Erster'):s.choice<0?'Zu langsam':s.choice===8?'Ausgesetzt':s.choice===9?'Gekniffen':(s.kind==='TRAP'&&s.gained<0?'Mitten in die Falle!':'Leider falsch')+(s.gained<0?' −'+-s.gained:'')),
  s.fate?el('p',s.fate,'fate pop'):'',s.estimate||s.right<0?'':solved(s.choices[s.right]),s.took>0&&s.choice>=0&&s.choice<8?el('p','Deine Zeit: '+secs(s.took)+(s.fastest?'\nAm schnellsten richtig: '+s.fastest:''),'rows'):'',s.remark&&!ok?el('p',s.remark,'insult pop'):'',ok&&s.streak>1?el('p','🔥 '+s.streak+' richtige in Folge!','gold'):'',s.estimate?solved(s.solution,s.guess?'Dein Tipp: '+s.guess:''):answers(s),info(s),el('p',s.stats||'Platz '+s.rank,'tip'),s.remark&&ok?el('p',s.remark,'say pop'):'',s.table?score(s.table.filter((r,i)=>i<16||r[3])):'',el('p',s.next,'tip'),skip('Überspringen'))}
 else show(pic(s.rank===1?'🏆':s.rank===2?'🥈':s.rank===3?'🥉':s.avatar,'big pop'),el('h1',s.rank===1?'Du hast gewonnen!':'Platz '+s.rank+' von '+s.players),el('p',s.score+' Punkte'),s.table?score(s.table):'',...(s.leader?[btn('Noch eine Runde',()=>act('start'),'main'),btn('Einstellungen',()=>act('lobby'),'link')]:[el('p','Vielleicht gibt es noch eine Runde.')]))}""",
        style = """.insult{background:#b3202c;color:#fff;font-weight:650;font-size:33px;line-height:1.15;border-radius:24px;padding:26px 20px;text-wrap:balance;overflow-wrap:anywhere;box-shadow:0 10px 40px #b3202c88}.throw{display:grid;gap:18px}.throw button{font-size:23px;padding:20px 14px;overflow-wrap:anywhere}.deeper{background:#5a1a1a;font-size:19px;padding:17px}
.topic{display:flex;flex-direction:column;align-items:center;gap:5px;background:var(--glass);border:1px solid var(--line);border-radius:24px;padding:20px;font-size:20px}.topic small{color:#ffc857;font-size:16px;font-weight:500}.topic.on{border-color:#ffc857}
.inside{display:flex;flex-direction:column;gap:18px;padding:8px 2px 24px}.opt{display:flex;flex-direction:column;align-items:center;gap:14px;background:var(--glass);border:1px solid var(--line);border-radius:24px;padding:20px}.opt.on{border-color:#ffc857}.opt span{display:flex;flex-direction:column;gap:6px;font-size:18px}.opt small{color:#b6b6c0;font-size:16px;font-weight:430;line-height:1.4}
.opt>i{width:50px;height:30px;border-radius:99px;background:#ffffff26;position:relative;flex:none;transition:background .2s}.opt>i::after{content:"";position:absolute;left:4px;top:4px;width:22px;height:22px;border-radius:50%;background:#f7f4ec;transition:left .2s}.opt.on>i{background:#ffc857}.opt.on>i::after{left:24px}
.chips{display:grid;grid-template-columns:1fr 1fr;gap:14px;margin-top:6px}.chips button{background:var(--glass);border:1px solid var(--line);font-size:18px;padding:20px 12px;overflow-wrap:anywhere}.chips .on{background:#ffc857;color:#241a05}
.place{display:flex;gap:10px;align-items:center;background:#ffffff0d;text-align:center;font-size:17px;padding:16px;border:2px solid transparent}.g button,.throw button,.chips button{hyphens:auto;-webkit-hyphens:auto}.place b{flex:1;overflow-wrap:anywhere}.place.short b{flex:0 0 26px}.place span{flex:1.2;color:#ffc857;overflow-wrap:anywhere}.place.next{border-color:#ffc857}.place.next span{color:#a0a0a8;font-weight:430}
.g.boxes{grid-template-columns:repeat(3,1fr)}.g.boxes button{min-height:84px;font-size:16px}
.race{display:grid;grid-template-columns:1fr 1fr;gap:20px}.race button{font-size:22px;padding:50px 8px;border-radius:26px}.race.gone{opacity:.4}.claim{font-size:30px;min-height:110px;display:flex;align-items:center;justify-content:center;overflow-wrap:anywhere}
.jokers.lit .joker{animation:glow 1.8s ease-in-out infinite}@keyframes glow{50%{box-shadow:0 0 18px #ffc857aa}}.card{background:linear-gradient(160deg,#5a4112,#2a1f0a);border:2px solid #ffc857;border-radius:24px;padding:20px}.card h2{color:#ffc857;margin:0 0 8px}.card p{color:#f4f4f6}.solved{display:flex;flex-direction:column;gap:6px;background:linear-gradient(150deg,#33bd7a,#15764a);border-radius:26px;padding:22px 20px;box-shadow:0 12px 34px #1784514d}.solved small{font-size:16px;font-weight:500;opacity:.9}.solved b{font-size:30px;font-weight:600;line-height:1.15;overflow-wrap:anywhere}.src{display:block;margin-top:10px;color:#8f8f9a;font-size:13px}
.marks{display:flex;flex-direction:column;gap:10px}.marks div{display:flex;align-items:center;gap:10px;background:#ffffff0d;border-radius:18px;padding:14px 16px;text-align:center;font-weight:500;font-size:17px}.marks b{width:20px;flex:none}.marks span{flex:1;overflow-wrap:anywhere}.marks small{color:#fff;opacity:.85;font-size:13px}.marks .ok{background:#1c7d50}.marks .no{background:#a32d38}
.jokers{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px;margin-top:26px;padding-top:22px;border-top:1px solid var(--line)}.jokers p,.jokers h3,.jokers .link{grid-column:1/-1;margin:0}.joker{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:6px;background:linear-gradient(160deg,#5a4112,#2a1f0a);border:1.5px solid #ffc857;padding:16px 12px}.joker:only-of-type,.joker:nth-of-type(odd):last-of-type{grid-column:1/-1}.joker b{overflow-wrap:anywhere;hyphens:auto;-webkit-hyphens:auto;max-width:100%}.fate{background:linear-gradient(120deg,#4a1d5e,#1e1440);border:1px solid #b78cff88;color:#efe3ff;border-radius:20px;padding:14px 18px;font-size:17px;font-weight:500;line-height:1.35}.joker.evil{background:linear-gradient(160deg,#5b1747,#260a22);border-color:#ff7ad9}.joker.evil b{color:#ffb3ea}.pest{position:fixed;left:50%;top:84px;transform:translateX(-50%);z-index:55;background:#ff7ad9;color:#2a0722;font-weight:600;font-size:19px;border-radius:99px;padding:12px 24px;white-space:nowrap;pointer-events:none}.nag{position:fixed;z-index:54;background:#fff;color:#1a1014;font-weight:600;font-size:17px;border-radius:20px;padding:12px 18px;pointer-events:none;max-width:56vw;box-shadow:0 10px 30px #000a}.fogged button{animation:fogged 7s linear both!important}@keyframes fogged{0%,35%{filter:blur(11px)}100%{filter:none}}.flip{transform:rotate(180deg);transition:transform .4s}.gum{pointer-events:none;filter:saturate(.35)}.gum button{animation:gum 1s ease-in-out infinite!important}@keyframes gum{50%{transform:scaleY(.86) skewX(4deg)}}.ants button{font-size:11px!important;transition:transform .4s!important}.joker b{font-size:18px;color:#ffd98a}.joker small{font-size:15px;font-weight:430;line-height:1.35;color:#f0e6d0}.whom{background:var(--glass);border:1px solid var(--line);padding:18px 10px}.g small{display:block;font-size:13px;font-weight:500}
.buzz{align-self:center;width:min(74vw,320px);aspect-ratio:1;border-radius:50%;font-size:38px;font-weight:650;color:#fff;background:radial-gradient(circle at 38% 30%,#5fe08f,#1f9a55 60%,#0f5a30);border:10px solid #2a251b;box-shadow:0 14px 0 #0c3d22,0 24px 40px #000a;touch-action:none}.buzz.red{background:radial-gradient(circle at 38% 30%,#ff6b5e,#d3202c 60%,#8f0f1a);font-size:28px}.buzz:active,.buzz:disabled{transform:translateY(10px);box-shadow:0 4px 0 #000a}
.map{width:100%;position:relative}.atlas{display:block;width:100%;height:52vh;border-radius:24px;border:1px solid var(--line);touch-action:none;background:#10304c}.near{position:absolute;right:12px;bottom:12px;display:flex;flex-direction:column;gap:12px}.near button{width:54px;height:54px;padding:0;font-size:26px;border-radius:50%;background:#0b1e33d9;border:1px solid #ffffff3d}
.her{position:relative;flex:none;width:128px;height:128px;margin:26px auto 4px;border-radius:50%;background:radial-gradient(circle at 34% 28%,#8d8da3,#1b1b24 68%);box-shadow:0 0 60px #ff5d5d88;animation:her var(--rush,.6s) ease-in-out infinite alternate}.her.gold1{background:radial-gradient(circle at 34% 28%,#ffe9a8,#b97a10 70%)}.her.fat{width:164px;height:164px}.her i{position:absolute;display:block}.her .eye{left:24%;top:34%;width:22%;height:24%;border-radius:50%;background:radial-gradient(circle at 50% 60%,#15151c 34%,#fff 38%)}.her .eye.r{left:54%}.her .mouth{left:35%;top:66%;width:30%;height:14%;border-radius:0 0 40px 40px;background:#15151c}.her .fuse{right:2%;top:-16%;width:20px;height:20px;border-radius:50%;background:#fff;box-shadow:0 0 12px 6px #ffc857,0 0 26px 12px #ff8a3d;animation:spark .18s linear infinite alternate}@keyframes her{from{transform:rotate(-5deg) scale(.96)}to{transform:rotate(5deg) scale(1.07)}}@keyframes spark{to{transform:scale(.6)}}
.quake{animation:quake .09s linear 10 alternate}@keyframes quake{from{transform:translate(-7px,4px)}to{transform:translate(7px,-4px)}}.shake{animation:shake .35s linear infinite}@keyframes shake{25%{transform:rotate(-7deg)}75%{transform:rotate(7deg)}}""",
    )
}
