package com.nuvio.app.features.games

/** The quiz on the phones. */
internal object QuizPage {
    const val TITLE = "Archi’s Quiz Time"
    val html: String = PhonePage.of(
        title = TITLE, icon = "🎤",
        draw = """function lead(s){
 const pick=(what,list,now,unit)=>row(...list.map(n=>btn(n+(unit||''),()=>act(what,n),n===now?'on':'')));
 const people=s.people.map(([n,a,t,off,own])=>{const r=el('div',null,'man'+(off?' off':''));r.append(el('span',a+' '+n+(own?' 👑':'')));
  if(s.teams)r.append(btn(t==='1'?'Weiß':'Gold',()=>act('team',n)));if(!own)r.append(btn('👑',()=>act('lead',n)),btn('✕',()=>act('remove',n)));return r});
 const again=m.classList.contains('top'),y=scrollY;
 show(el('h1','Du bist Spielleiter 👑'),el('p',(handy?'Stell das Spiel hier ein.':'Stell das Spiel hier oder am großen Bildschirm ein.')+' Mit 👑 gibst du die Leitung weiter.'),btn("Los geht's!",()=>act('start'),'main'),rules(s),
  el('h3','Mitspieler'),...people,el('h3','Spielart'),row(btn('Jeder gegen jeden',()=>act('teams','0'),s.teams?'':'on'),btn('Zwei Teams',()=>act('teams','1'),s.teams?'on':'')),
  el('h3','Dauer'),pick('rounds',[5,10,15,20],s.minutes?0:s.roundsSet,' Fragen'),pick('minutes',[10,20,45],s.minutes,' Minuten'),el('p','Nach Minuten gespielt, gibt es eine Bestenliste.'),
  el('h3','Extras'),row(btn('🎲 Sonderrunden',()=>act('surprises',s.surprises?'0':'1'),s.surprises?'on':''),btn('Viele Schätzfragen',()=>act('estimates',s.estimates?'0':'1'),s.estimates?'on':''),btn('🏰 Finale im Schloss',()=>act('finale',s.finale?'0':'1'),s.finale?'on':''),btn('💣 Oft Bombe',()=>act('bomb',s.bombs?'0':'1'),s.bombs?'on':''),btn('🧛 Alucard spielt mit',()=>act('bot',s.bot?'0':'1'),s.bot?'on':'')),
  el('h3','Zeit pro Frage'),pick('seconds',[10,20,30],s.seconds,' s'),
  el('h3','Schwierigkeit'),row(...['Gemischt','Leicht','Mittel','Schwer'].map((n,i)=>btn(n,()=>act('level',i),i===s.level?'on':''))),
  el('h3','Showmaster'),row(...['Brav','Frech','Gnadenlos','Aus'].map((n,i)=>btn(n,()=>act('tone',i),i===s.tone?'on':''))),
  el('h3','Kategorien'),row(btn('Alle',()=>act('category'),s.chosen.length?'':'on'),...s.categories.map(c=>btn(c,()=>act('category',c),s.chosen.includes(c)?'on':''))),
  btn('Name und Gesicht ändern',()=>{editing=true;join()},'link'),btn('Mein Spielerpass',passport,'link'));m.className='top';if(again)scrollTo(0,y)}
const LOOK=()=>handy?'':'👀 Schau auf den großen Bildschirm!',SENT=()=>handy?'✅ Antwort ist drin.':'✅ Antwort ist drin. Schau auf den großen Bildschirm!';
const took=()=>Math.max(0,Math.round(total-Math.max(0,endAt-performance.now()))),asks=s=>s.question?el('p',s.question,'q'):'';
const say1=(...n)=>show(...n,duo(cur.leader?btn('Überspringen',()=>act('next'),'link'):'',hold(),cur.leader?stop():''));
function bomb(s){
 if(s.stage==='INTRO'){show(el('div','💣','big pop'),el('h1','Die Bombe!','gold'),el('p','Hast du sie, lös schnell die kleine Aufgabe und wirf sie jemandem zu. Bei wem sie hochgeht, der verliert 1000 Punkte.'),el('p',s.mine?'Du fängst an!':s.holder+' fängt an.','tip'),hold());return}
 if(s.stage==='BOOM'){if(navigator.vibrate)navigator.vibrate(s.mine?[300,80,500]:80);show(el('div',s.mine?'💥':'😎','big pop'),el('h1',s.mine?'Bumm! '+(s.lost?'−'+s.lost+' Punkte':'Zum Glück hattest du nichts zu verlieren.'):'Überlebt! +'+s.gained),el('p',s.mine?'':s.holder+' hat es erwischt.'),hold());return}
 if(!s.mine){show(el('div','😅','big'),el('h1',s.holder+' hat die Bombe'),el('p','Mach dich bereit, gleich kann sie bei dir landen!','tip'),duo(hold(),s.leader?stop():''));return}
 if(navigator.vibrate&&!s.throwing)navigator.vibrate(60);
 const g=el('div',null,'throw'),tip=el('p',s.wait?'Falsch! Kurz warten …':s.throwing?'Schnell weg damit!':'Du hast die Bombe!','bomb');let done=false;
 const list=s.buttons.map((t,n)=>{const b=el('button',t,'c'+n%4);b.onclick=()=>{if(done)return;done=true;list.forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));const go=(k=0)=>post('hot',{id,turn:s.turn,choice:n}).catch(()=>{if(k<6)setTimeout(()=>go(k+1),120)});go()};return b});
 if(s.wait){list.forEach(b=>b.disabled=true);setTimeout(()=>{list.forEach(b=>b.disabled=false);tip.textContent='Nächster Versuch!'},s.wait+60)}
 g.append(...list);show(el('div','💣','big shake'),tip,el('h1',s.task),g)}
function castle(s){
 const n=x=>(x<0?'−':'+')+Math.abs(x);
 if(s.stage==='INTRO')say1(el('div','🏰','big pop'),el('h1','Das Finale: Alucards Schloss','gold'),rules(s));
 else if(s.stage==='DONE')say1(el('div',s.gain>0?'💰':s.gain<0?'🦇':'🚪','big pop'),el('h1',s.gain?n(s.gain)+' Punkte im Schloss':'Mit leeren Händen'),el('p',s.found),s.table?score(s.table):'',el('p','Gleich kommt die Siegerehrung.','tip'));
 else if(s.stage==='SHOW'){if(navigator.vibrate)navigator.vibrate(s.icon==='🧛'?[200,60,400]:40);say1(el('div',s.icon,'big pop'),el('h1','Raum '+s.room),el('p',s.found,'tip'),el('p',s.inside?'Deine Beute: '+s.loot+' Punkte':'Du bist draußen.','gold'))}
 else if(!s.inside)show(el('div','🚪','big'),el('h1','Du bist draußen'),el('p',s.icon==='🧛'?'Alucard hat dich erwischt.':'Deine Punkte sind in Sicherheit. Die anderen überlegen noch.','tip'),duo(hold(),s.leader?stop():''));
 else if(s.deeper>=0)show(el('div',s.deeper?'🕯️':'🚪','big pop'),el('h1',s.deeper?'Du gehst tiefer hinein':'Du gehst raus'),el('p','Verrat es niemandem! Die anderen überlegen noch.','tip'),hold());
 else{let done=false;const go=v=>()=>{if(done)return;done=true;const again=(k=0)=>post('castle',{id,room:s.room,go:v}).catch(()=>{if(k<20)setTimeout(()=>again(k+1),150)});again()};
  show(el('p','Deine Beute'),el('div',s.loot,'big gold pop'),el('p','Im nächsten Raum liegen '+s.worth+' Punkte. Oder Alucard wacht auf …','tip'),btn('🕯️ Tiefer hinein',go(1),'deeper'),btn('🚪 Raus mit der Beute',go(0),'main'),hold())}}
function guess(s){
 const i=el('input'),tip=el('p',s.choice>=0?SENT():LOOK(),'tip'),b=btn('Schätzen',()=>{const n=i.value.replace(/\D/g,'');if(!n||picked>=0)return i.focus();picked=1;pend={round:s.round,number:n,took:took()};i.disabled=b.disabled=true;tip.textContent=SENT();i.blur();send()},'main');
 picked=s.choice>=0?1:pend&&pend.round===s.round?1:-1;i.inputMode='numeric';i.maxLength=9;i.placeholder='Deine Zahl';i.autocomplete='off';i.onkeydown=e=>{if(e.key==='Enter')b.click()};
 if(picked>=0){i.value=s.guess||pend?.number||'';i.disabled=b.disabled=true;tip.textContent=SENT()}
 show(asks(s),tip,i,b,duo(hold(),s.leader?stop():''));if(picked<0)i.focus()}
const rules=s=>{const r=el('div',null,'rules');r.append(el('h3','So geht’s'),...(s.rules||[]).map(t=>el('p',t)));return r};
function ask(s){
 const g=el('div',null,'g'),tip=el('p',s.choice>=0?SENT():LOOK(),'tip');picked=s.choice>=0?s.choice:pend&&pend.round===s.round?pend.choice:-1;if(picked>=0)tip.textContent=SENT();
 s.choices.forEach((t,n)=>{const b=el('button',t,'c'+n);if(picked>=0)b.classList.add(picked===n?'pick':'dim');
  let at;b.onpointerdown=()=>{at=took()};
  b.onclick=()=>{if(picked>=0)return;const t=at??took();picked=n;tip.textContent=SENT();[...g.children].forEach((x,k)=>x.classList.add(k===n?'pick':'dim'));if(navigator.vibrate)navigator.vibrate(20);
   pend={round:s.round,choice:n,took:t};send()};g.append(b)});
 show(asks(s),s.special?el('p',s.special,'gold'):'',tip,g,duo(hold(),s.leader?stop():''))}
// The answer goes out again until the game has it: a short hiccup must not cost anyone the points.
const send=(n=0)=>{const p=pend;if(p)post('number' in p?'guess':'answer',{id,...p}).catch(()=>{if(pend===p&&n<20)setTimeout(()=>send(n+1),150)})};
function draw(s){
 if(s.faces)faces=s.faces;if(s.known&&!name)name=s.name;
 // The round started while somebody was still changing the name.
 if(s.known&&s.phase!=='LOBBY'&&s.phase!=='END')editing=false;
 if(editing)return;
 if(!s.known){
  // Known from before: straight in again, unless the host took this phone out.
  if(name&&!asked&&!s.removed){asked=true;enter(name).then(()=>{shown='';tick()}).catch(()=>{asked=false});return}
  const gone=s.paused?s.missing:[],k='join'+gone+JSON.stringify(s.profiles||[]);
  if(shown!==k){shown=k;who.textContent=GAME;pts.textContent='';bar.style.visibility='hidden';join(gone,s.profiles)}return}
 if(s.phase==='LOBBY'||s.phase==='END')pend=null;
 if(s.phase==='QUESTION'&&!s.paused&&s.choice<0&&pend&&pend.round===s.round)send();
 asked=false;if(s.avatar!==avatar){avatar=s.avatar;save('avatar',avatar)}
 who.textContent=s.avatar+' '+s.name+(s.teams?(s.team?' · Team Weiß':' · Team Gold'):'');pts.textContent=s.phase==='LOBBY'?'':s.score+' Punkte';
 endAt=performance.now()+s.left;total=s.total;hot=s.phase==='QUESTION'||s.stage==='CHOOSE';bar.style.visibility=hot?'visible':'hidden';
 if(s.paused){hot=false;bar.style.visibility='hidden'}
 const key=s.phase+s.round+[s.stage,s.turn,s.room,s.deeper]+!!s.paused+!!s.leader+(s.paused?s.missing+'/'+s.goesOn+s.pausedBy:'')+(s.people?JSON.stringify([s.people,s.teams,s.roundsSet,s.minutes,s.estimates,s.bombs,s.finale,s.surprises,s.bot,s.seconds,s.level,s.tone,s.chosen]):'')+(s.phase==='LOBBY'?s.leadName+s.rules:'');if(key===shown)return;shown=key;
 if(s.paused){const names=s.missing.join(', ');if(s.goesOn)show(el('div',s.goesOn,'big gold pop'),el('h1','Gleich geht es weiter'),el('p',LOOK(),'tip'));else show(el('div','⏸️','big pop'),el('h1','Pause'),
  el('p',names?'Wir warten auf '+names+'. Sobald alle zurück sind, geht es weiter.':s.stopped?'Du hast angehalten.':s.pausedBy?s.pausedBy+' hat angehalten.':'Das Spiel wurde angehalten.'),
  s.leader||s.stopped?btn(names?'Ohne '+names+' weitermachen':'Weiter',()=>act('resume'),'main'):'',s.leader?stop():'',quit())}
 else if(s.phase==='LOBBY'&&s.leader)lead(s);
 else if(s.phase==='LOBBY'){const c=el('button','Name und Gesicht ändern','link');c.onclick=()=>{editing=true;join()};show(el('div',s.avatar,'big pop'),el('h1','Du bist dabei, '+s.name+'!'),el('p',s.title,'gold'),s.record?el('p',s.record,'tip'):'',el('p','Gleich geht es los. Spielleiter ist '+s.leadName+'.'),rules(s),c,btn('Mein Spielerpass',passport,'link'))}
 else if(s.phase==='READY')show(el('p','Frage '+(s.round+1)+(s.rounds?' von '+s.rounds:s.minutesLeft>0?' · noch '+s.minutesLeft+(s.minutesLeft===1?' Minute':' Minuten'):'')),el('h1',s.category,'gold pop'),s.special?el('p',s.special,'gold pop'):'',el('p',s.double?'Letzte Frage: Sie zählt doppelt!':'Mach dich bereit …'),el('p',LOOK(),'tip'));
 else if(s.phase==='QUESTION')s.estimate?guess(s):ask(s);
 else if(s.phase==='BOMB')bomb(s);
 else if(s.phase==='FINALE')castle(s);
 else if(s.phase==='REVEAL'){const ok=s.choice===s.right;if(navigator.vibrate)navigator.vibrate(ok?[40,60,40]:120);show(el('div',ok?'🎉':(s.choice<0?'⏰':'😬'),'big pop'),el('h1',s.estimate&&s.choice>=0?(ok?'Am nächsten dran! +':'Geschätzt: +')+s.gained:ok?'Richtig! +'+s.gained:(s.choice<0?'Zu langsam':'Leider falsch')),
  ok&&s.streak>1?el('p','🔥 '+s.streak+' richtige in Folge!','gold'):'',el('p',s.estimate?'Richtig war: '+s.solution+(s.guess?'. Du: '+s.guess:''):ok?'Du bist auf Platz '+s.rank+'.':'Richtig war: '+s.choices[s.right]),s.remark?el('p',s.remark,'say pop'):'',s.table?score(s.table.filter((r,i)=>i<5||r[3])):'',el('p',s.next,'tip'),...(s.leader?[btn('Überspringen',()=>act('next'),'main'),duo(hold(),stop())]:[hold()]))}
 else show(el('div',s.rank===1?'🏆':s.rank===2?'🥈':s.rank===3?'🥉':s.avatar,'big pop'),el('h1',s.rank===1?'Du hast gewonnen!':'Platz '+s.rank+' von '+s.players),el('p',s.score+' Punkte'),s.table?score(s.table):'',...(s.leader?[btn('Noch eine Runde',()=>act('start'),'main'),btn('Einstellungen',()=>act('lobby'),'link')]:[el('p','Vielleicht gibt es noch eine Runde.')]))}""",
        style = """.throw{display:grid;gap:12px}.throw button{font-size:23px;padding:20px 14px;overflow-wrap:anywhere}.deeper{background:#5a1a1a;font-size:19px;padding:17px}
.shake{animation:shake .35s linear infinite}@keyframes shake{25%{transform:rotate(-7deg)}75%{transform:rotate(7deg)}}""",
    )
}
