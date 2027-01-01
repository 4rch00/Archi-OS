package com.nuvio.app.features.games

/** "Die Arch-i-Karte" on the phones: the own cards, and nobody else sees them. */
internal object CardPage {
    const val TITLE = "Die Arch-i-Karte"
    private const val STYLE = """
.hand{display:grid;grid-template-columns:repeat(auto-fill,minmax(82px,1fr));gap:14px;align-content:start}
.card{position:relative;aspect-ratio:5/7;border-radius:14px;border:3px solid #f7f4ec;color:#fff;font-weight:650;font-size:36px;display:flex;align-items:center;justify-content:center;padding:0;box-shadow:0 4px 10px #0006;transition:opacity .2s,transform .1s}
.card:active{transform:scale(.95)}.card i{position:absolute;left:7px;top:4px;font-style:normal;font-size:15px}.card b{position:absolute;right:7px;bottom:4px;font-size:15px}.card small{font-size:13px;line-height:1.15;padding:0 3px}
.k0{background:#c98a12}.k1{background:#2f6fd6}.k2{background:#219a63}.k3{background:#cf3f4c}.kw{background:linear-gradient(135deg,#1c1c20,#3a3a44)}.no{opacity:.3}
.table{display:flex;align-items:center;justify-content:center;gap:16px}.table .card{width:92px;font-size:42px;flex:none}.table div.side{text-align:center;display:flex;flex-direction:column;gap:6px}
.who{display:flex;flex-wrap:wrap;gap:10px;justify-content:center}.who span{background:var(--glass);border-radius:99px;padding:8px 14px;font-size:15px;font-weight:500}.who span.on{background:#ffc857;color:#241a05}
.now{font-size:21px;font-weight:600;margin:0}.now.my{color:#ffc857}.act{display:flex;gap:18px;margin:4px 0 10px}.act:empty{display:none}.act button{flex:1;padding:19px 10px;font-size:18px}.plain{background:#ffffff1a;border:1px solid var(--line)}.call{background:linear-gradient(#ff7a7a,#cf3f4c);animation:pop .4s both}
.wish{display:grid;grid-template-columns:1fr 1fr;gap:18px}.wish button{font-size:22px;padding:42px 0;border-radius:26px}"""

    val html: String = PhonePage.of(
        title = TITLE, icon = "🃏", style = STYLE,
        draw = """const SIGN=['★','●','▲','■'],COLOR=['Gold','Blau','Grün','Rot'],PRINT={SKIP:'🚫',TURN:'🔄',TWO:'+2',WISH:'🎨',ARCHI:'+4',BITE:'🧛'},WORD={SKIP:'Aussetzen',TURN:'Kehrtwende',TWO:'Zieh zwei',WISH:'Farbwunsch',ARCHI:'Arch-i-Karte',BITE:'Alucard'};
const paint=(kind,color,number,tag)=>{const c=el(tag||'div',kind==='NUMBER'?number:PRINT[kind],'card '+(color<0?'kw':'k'+color));
 c.append(el('i',color<0?'✦':SIGN[color]),el('b',color<0?'✦':SIGN[color]));c.setAttribute('aria-label',(kind==='NUMBER'?number:WORD[kind])+(color<0?'':' in '+COLOR[color]));return c};
// Goes out once more if the answer gets lost; the game itself takes every card only once.
const move=(p,d)=>{const go=()=>post(p,{id,...d});go().catch(go).then(()=>{shown='';tick()}).catch(()=>{});if(navigator.vibrate)navigator.vibrate(20)};
let asking=null,mineBefore=false;
const choose=(c)=>{asking=c;show(el('h1','Welche Farbe wünschst du dir?'),(()=>{const w=el('div',null,'wish');COLOR.forEach((n,i)=>w.append(btn(SIGN[i]+' '+n,()=>{asking=null;move('play',{card:c,wish:i})},'k'+i)));return w})(),btn('Doch nicht',()=>{asking=null;shown='';tick()},'link'))};
const trade=(c,who)=>{asking=c;show(el('h1','Mit wem tauschst du alle Karten?'),(()=>{const w=el('div',null,'wish');who.forEach((n,i)=>w.append(btn(n,()=>{asking=null;move('play',{card:c,target:n})},'k'+i%4)));return w})(),btn('Doch nicht',()=>{asking=null;shown='';tick()},'link'))};
const rules=s=>{const r=el('div',null,'rules');r.append(el('h3','So geht’s'),...(s.rules||[]).map(t=>el('p',t)));return r};
function lead(s){
 const pick=(what,list,now,word)=>row(...list.map(n=>btn(word(n),()=>act(what,n),n===now?'on':''))),yes=(what,label,on)=>btn(label,()=>act(what,on?'0':'1'),on?'on':'');
 const people=s.people.map(([n,a,t,off,own])=>{const r=el('div',null,'man'+(off?' off':''));r.append(el('span',a+' '+n+(own?' 👑':'')));if(!own)r.append(btn('👑',()=>act('lead',n)),btn('✕',()=>act('remove',n)));return r});
 const again=m.classList.contains('top'),y=scrollY,go=btn("Karten geben!",()=>act('start'),'main');if(s.seated<2){go.disabled=true;go.style.opacity=.4}
 show(el('h1','Du bist Spielleiter 👑'),s.record?el('p',s.record,'tip'):'',go,s.seated<2?el('p','Allein geht es nicht: Hol jemanden dazu oder lass Alucard mitspielen.'):'',rules(s),el('h3','Mitspieler'),...people,
  el('h3','Gewonnen hat, wer zuerst'),pick('wins',[1,2,3,5],s.target,n=>n===1?'1 Runde gewinnt':n+' Runden gewinnt'),el('h3','Zeit pro Zug'),pick('seconds',[20,30,60],s.seconds,n=>n+' s'),
  el('h3','Extras'),row(yes('bot','🧛 Alucard spielt mit',s.bot),yes('stack','Karten weitergeben',s.stack),yes('swap','7 tauscht, 1 wandert',s.swap),yes('jump','Reinwerfen',s.jump),yes('pull','Ziehen, bis es passt',s.pull),yes('talk','Sprüche',s.talk)),
  btn('Name und Gesicht ändern',()=>{editing=true;join()},'link'),swap(s),btn('Mein Spielerpass',passport,'link'));m.className='top';if(again)scrollTo(0,y)}
function table(s){
 const y=m.querySelector('.hand')?scrollY:0,over=el('div',null,'table'),side=el('div',null,'side');
 if(s.top){const t=paint(...s.top);if(s.top[1]<0)t.className='card k'+s.color;over.append(t)}
 side.append(el('p',s.turn?'Du bist dran!':s.turnName+' ist dran.','now'+(s.turn?' my':'')),el('p',s.pending?s.pending+' Karten warten auf dich.'.replace('auf dich',s.turn?'auf dich':'auf '+s.turnName):'Farbe: '+SIGN[s.color]+' '+COLOR[s.color]),el('p',s.news));over.append(side);
 const who_=el('div',null,'who');s.others.forEach(([n,c,t])=>who_.append(el('span',n+' · '+c,t?'on':'')));
 const acts=el('div',null,'act');
 if(s.turn&&!s.drawn)acts.append(btn(s.pending?s.pending+' ziehen':'Karte ziehen',()=>move('draw'),'plain'));if(s.drawn)acts.append(btn('Behalten',()=>move('keep'),'plain'));
 if(s.call)acts.append(btn('Archi!',()=>move('call'),'call'));if(s.catch.length)acts.append(btn('Erwischt: '+s.catch[0]+'!',()=>move('catch'),'call'));
 const hand=el('div',null,'hand');s.hand.forEach(([n,k,c,z,ok,sw])=>{const b=paint(k,c,z,'button');if(!ok)b.classList.add('no');b.disabled=!ok;b.onclick=()=>(k==='WISH'||k==='ARCHI')&&s.hand.length>1?choose(n):sw&&s.hand.length>1&&s.rivals.length>1?trade(n,s.rivals):move('play',{card:n});hand.append(b)});
 show(who_,over,acts,s.watching?el('p','Du schaust zu und bist in der nächsten Runde dabei.','tip'):hand,duo(hold(),''));m.className='top';scrollTo(0,y)}
function draw(s){
 if(s.faces)faces=s.faces;if(s.known&&!name)name=s.name;if(s.known&&s.phase!=='LOBBY'&&s.phase!=='END')editing=false;if(editing)return;
 if(!s.known){
  if(name&&!asked&&!s.removed){asked=true;enter(name).then(()=>{shown='';tick()}).catch(e=>{if(e&&e.pin)unlock(name,avatar,e.pin);else asked=false});return}
  const gone=s.paused?s.missing:[],k='join'+gone+JSON.stringify(s.profiles||[]);
  if(shown!==k){shown=k;who.textContent=GAME;pts.textContent='';bar.style.visibility='hidden';join(gone,s.profiles)}return}
 asked=false;if(s.avatar!==avatar){avatar=s.avatar;save('avatar',avatar)}
 named(who,s.avatar,s.name);pts.textContent=s.phase==='LOBBY'?'':s.wins+' von '+s.target+' Siegen';
 const mine=s.phase==='PLAY'&&s.turn&&!s.paused;endAt=performance.now()+s.left;total=s.total;hot=mine;bar.style.visibility=mine?'visible':'hidden';
 if(mine&&!mineBefore&&navigator.vibrate)navigator.vibrate([60,60,60]);mineBefore=mine;if(!mine&&!s.hand)asking=null;if(asking!=null)return;
 const {left:l,moves,v,...rest}=s,key=JSON.stringify(rest);if(key===shown)return;shown=key;
 if(s.paused){const names=s.missing.join(', ');if(s.goesOn)show(el('div',s.goesOn,'big gold pop'),el('h1','Gleich geht es weiter'));else show(el('div','⏸️','big pop'),el('h1','Pause'),
  el('p',names?'Wir warten auf '+names+'. Sobald alle zurück sind, geht es weiter.':s.mine?'Du hast angehalten.':s.pausedBy?s.pausedBy+' hat angehalten.':'Das Spiel wurde angehalten.'),
  s.leader||s.mine?btn(names?'Ohne '+names+' weitermachen':'Weiter',()=>act('resume'),'main'):'',s.leader?stop():'',quit())}
 else if(s.phase==='LOBBY'&&s.leader)lead(s);
 else if(s.phase==='LOBBY')show(pic(s.avatar,'big pop'),el('h1','Du bist dabei, '+s.name+'!'),el('p',GAME,'gold'),s.record?el('p',s.record,'tip'):'',el('p','Gleich geht es los. Spielleiter ist '+s.leadName+'.'),rules(s),btn('Name und Gesicht ändern',()=>{editing=true;join()},'link'),btn('Mein Spielerpass',passport,'link'));
 else if(s.phase==='PLAY')table(s);
 else{const end=s.phase==='END',t=el('div',null,'rules');t.append(...s.table.map(([n,w])=>el('p',n+' · '+w+(w===1?' Sieg':' Siege'))));
  show(el('div',s.won?(end?'🏆':'🎉'):s.loser?'🃏':s.avatar,'big pop'),el('h1',s.won?(end?'Du hast gewonnen!':'Die Runde gehört dir!'):s.loser?'Tja, du hast die Arch-i-Karte!':s.winner?s.winner+' gewinnt'+(end?'!':' die Runde.'):'Das war’s!'),t,
   ...(s.leader?(end?[btn('Noch ein Spiel',()=>act('start'),'main'),btn('Einstellungen',()=>act('lobby'),'link')]:[btn('Nächste Runde',()=>act('next'),'main'),stop()]):[el('p',end?'Vielleicht gibt es noch ein Spiel.':'Gleich wird neu gegeben.')]))}}""",
    )
}
