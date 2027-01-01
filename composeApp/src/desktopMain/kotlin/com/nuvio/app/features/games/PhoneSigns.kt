package com.nuvio.app.features.games

/**
 * iPhones cannot vibrate from a web page and may not keep their screen on. There the screen flashes and a
 * short tone comes instead, and whoever joins is told once what is different.
 */
internal const val PhoneSigns = """
if(/iP(hone|ad|od)/.test(navigator.userAgent)||navigator.platform==='MacIntel'&&navigator.maxTouchPoints>1){(()=>{
 let audio=null;
 addEventListener('touchend',()=>{try{audio=audio||new (window.AudioContext||window.webkitAudioContext)();if(audio.state!=='running')audio.resume()}catch(e){}},{passive:true});
 const beep=(at,ms)=>{if(!audio||audio.state!=='running')return;const o=audio.createOscillator(),g=audio.createGain(),t=audio.currentTime+at/1000,d=Math.max(.05,ms/1000);
  o.frequency.value=ms>150?220:520;g.gain.setValueAtTime(.0001,t);g.gain.linearRampToValueAtTime(.22,t+.01);g.gain.linearRampToValueAtTime(.0001,t+d);o.connect(g);g.connect(audio.destination);o.start(t);o.stop(t+d+.02)};
 const light=document.createElement('div');light.style.cssText='position:fixed;inset:0;z-index:9998;pointer-events:none;opacity:0;border:14px solid #fff;box-shadow:inset 0 0 90px #fff;box-sizing:border-box;border-radius:44px';
 const flash=(at,ms)=>setTimeout(()=>{if(!light.isConnected)document.body.append(light);light.style.transition='none';light.style.opacity=.95;setTimeout(()=>{light.style.transition='opacity .22s';light.style.opacity=0},Math.max(70,ms))},at);
 navigator.vibrate=p=>{let at=0;[].concat(p).forEach((ms,i)=>{if(i%2===0){if(ms>25)flash(at,ms);beep(at,ms)}at+=ms});return true};
 const tell=()=>{try{if(sessionStorage.iosTold)return;sessionStorage.iosTold=1}catch(e){}
  const b=document.createElement('div');b.style.cssText='position:fixed;left:14px;right:14px;bottom:18px;z-index:9999;background:#1c1c1f;color:#f5f5f7;border:1px solid #3a3a3f;border-radius:20px;padding:18px;font:16px/1.45 -apple-system,sans-serif;text-align:left;box-shadow:0 12px 40px #000c';
  b.innerHTML='<b style="font-size:18px">Du spielst mit dem iPhone</b><br>• Vibrieren erlaubt Apple hier nicht. Dafür blinkt der Bildschirm und es piepst kurz.<br>• Für den Ton: Stummschalter aus und etwas lauter stellen.<br>• Damit das Handy nicht einschläft: Einstellungen › Anzeige › Automatische Sperre auf 5 Minuten.<br>• Bleib auf dieser Seite. Wechselst du die App, macht das Handy Pause und verbindet sich danach neu.';
  const ok=document.createElement('button');ok.textContent='Alles klar';ok.style.cssText='display:block;width:100%;margin-top:14px;padding:13px;border:0;border-radius:14px;background:#f5f5f7;color:#111;font:500 17px -apple-system,sans-serif';ok.onclick=()=>b.remove();b.append(ok);document.body.append(b)};
 if(document.body)tell();else addEventListener('DOMContentLoaded',tell)})()}
"""
