import { spawn } from 'node:child_process';
const CHROME=process.argv[2], PORT=9363, sleep=ms=>new Promise(r=>setTimeout(r,ms));
const chrome=spawn(CHROME,['--headless=new','--disable-gpu','--hide-scrollbars','--remote-debugging-port='+PORT,'--user-data-dir='+process.env.TEMP+'\\hd-v198-probe','about:blank'],{stdio:'ignore'});
let t;for(let i=0;i<60;i++){try{t=await(await fetch('http://127.0.0.1:'+PORT+'/json/list')).json();if(t.some(x=>x.type==='page'))break}catch{}await sleep(200)}
const ws=new WebSocket(t.find(x=>x.type==='page').webSocketDebuggerUrl);await new Promise(r=>ws.addEventListener('open',r,{once:true}));
let id=0;const p=new Map();ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){const{res,rej}=p.get(m.id);p.delete(m.id);m.error?rej(new Error(JSON.stringify(m.error))):res(m.result)}});
const rpc=(method,params={})=>new Promise((res,rej)=>{const i=++id;p.set(i,{res,rej});ws.send(JSON.stringify({id:i,method,params}))});
await rpc('Page.enable');await rpc('Runtime.enable');
await rpc('Emulation.setDeviceMetricsOverride',{width:1440,height:1100,deviceScaleFactor:1,mobile:false});
await rpc('Page.navigate',{url:'http://127.0.0.1:8765/index.html'});await sleep(2500);
const r=await rpc('Runtime.evaluate',{returnByValue:true,expression:`(()=>{const h=document.querySelector('.about-specialist-copy h1, .about-v30-copy h1');let out=[],e=h;while(e&&e!==document.documentElement){const c=getComputedStyle(e);out.push({tag:e.tagName+'.'+e.className,bg:c.backgroundColor,img:c.backgroundImage.slice(0,40),color:c.color,pad:c.padding});e=e.parentElement}const p=document.querySelector('.about-v30-primary');const b=p?getComputedStyle(p):null;const fb=document.querySelector('.about-v30-footer');return{chain:out,primary:{color:b.color,bg:b.backgroundImage.slice(0,60),border:b.borderColor},footerBg:fb?getComputedStyle(fb).backgroundImage.slice(0,80):null}})()`});
console.log(JSON.stringify(r.result.value,null,1));chrome.kill();
