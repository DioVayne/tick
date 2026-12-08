const {chromium}=require('playwright');const fs=require('fs');
(async()=>{const b=await chromium.launch();
const c=await b.newContext({viewport:{width:390,height:844},deviceScaleFactor:1,colorScheme:'dark',locale:'en-US',timezoneId:'Europe/Amsterdam',
 geolocation:{latitude:52.3676,longitude:4.8810},permissions:['geolocation'],recordVideo:{dir:'raw',size:{width:390,height:844}}});
const p=await c.newPage();fs.writeFileSync('tstart',String(Date.now()));
await p.goto('https://app.ticktodo.nl/demo',{waitUntil:'networkidle'});await p.waitForTimeout(2500);
// hide the demo banner (demo-only UI)
await p.evaluate(()=>{const c=[...document.querySelectorAll('body *')].filter(e=>/^This is a demo/.test((e.innerText||'').trim())&&/Create account/.test(e.innerText)&&!e.querySelector('#add-title'));c.sort((a,b)=>b.innerText.length-a.innerText.length);if(c[0])c[0].style.display='none';});
await p.evaluate(()=>{new MutationObserver(()=>{for(const e of document.querySelectorAll('body *'))if(e.children.length===0&&/Location not available/.test(e.textContent||'')){let x=e;while(x.parentElement&&x.parentElement!==document.body&&x.parentElement.innerText.trim()==='Location not available')x=x.parentElement;x.style.visibility='hidden';}}).observe(document.body,{subtree:true,childList:true,characterData:true});window.scrollTo(0,0);});
fs.writeFileSync('t0',String(Date.now()));
await p.waitForTimeout(1200);
await p.click('#add-title');await p.waitForTimeout(400);await p.keyboard.type('Buy groceries',{delay:90});await p.waitForTimeout(700);
await p.getByRole('button',{name:'Remind me at a place'}).click();await p.waitForTimeout(1500);
const plus=p.locator('.leaflet-control-zoom-in');for(let i=0;i<7;i++){await plus.click();await p.waitForTimeout(250);}
await p.getByRole('button',{name:/My location/}).first().click();await p.waitForTimeout(2500);
await p.getByRole('button',{name:/Save as favorite/}).click();await p.waitForTimeout(500);
await p.keyboard.type('Supermarket',{delay:70});await p.waitForTimeout(400);
await p.getByRole('button',{name:'Save',exact:true}).click();await p.waitForTimeout(1200);
const fav=p.getByRole('button',{name:/^Supermarket/}).first();if(await fav.count()){await fav.click();await p.waitForTimeout(800);}else console.log('no fav chip');
await p.getByRole('button',{name:'Use this place'}).click();await p.waitForTimeout(1500);
await p.click('#add-send');await p.waitForTimeout(1500);
// shared list: take it
const take=p.getByRole('button',{name:'Take it'}).first();await take.scrollIntoViewIfNeeded();await p.waitForTimeout(600);await take.click();await p.waitForTimeout(1800);
await p.evaluate(()=>window.scrollTo({top:0,behavior:'smooth'}));await p.waitForTimeout(900);
// illustration: Android notification
await p.evaluate(()=>{const mk=(tag,st,txt)=>{const e=document.createElement(tag);Object.assign(e.style,st);if(txt)e.textContent=txt;return e;};
const d=mk('div',{position:'fixed',left:'10px',right:'10px',top:'-150px',zIndex:99999,background:'#2b2f36',borderRadius:'20px',padding:'14px 16px',boxShadow:'0 12px 40px #000c',transition:'top .45s ease',fontFamily:'Roboto,system-ui,sans-serif'});
const head=mk('div',{display:'flex',alignItems:'center',gap:'8px',fontSize:'12px',color:'#94a3b8'});
const ic=mk('span',{width:'18px',height:'18px',borderRadius:'5px',background:'#111827',display:'inline-flex',alignItems:'center',justifyContent:'center',color:'#fcd34d',fontSize:'12px',fontWeight:'700'},'✓');
head.append(ic,document.createTextNode('Tick · now'));
const t=mk('div',{fontWeight:'700',fontSize:'15px',marginTop:'6px',color:'#f1f5f9'},'Buy groceries');
const sub=mk('div',{fontSize:'13px',color:'#cbd5e1',marginTop:'2px'},"You're at Supermarket");
const act=mk('div',{display:'flex',gap:'22px',marginTop:'10px',fontSize:'13px',color:'#8ab4f8',fontWeight:'600'});act.append(mk('span',{},'Tick off'),mk('span',{},'Open'));
d.append(head,t,sub,act);
const l=mk('div',{position:'fixed',left:'50%',transform:'translateX(-50%)',bottom:'118px',zIndex:99999,background:'#fcd34d',color:'#111827',fontWeight:'700',fontSize:'13px',padding:'6px 12px',borderRadius:'999px',opacity:'0',transition:'opacity .4s',fontFamily:'system-ui,sans-serif',whiteSpace:'nowrap'},'Illustration: the notification in the Android app');
const dim=mk('div',{position:'fixed',inset:'0',background:'#000',opacity:'0',transition:'opacity .4s',zIndex:99998});
document.body.append(dim,d,l);requestAnimationFrame(()=>requestAnimationFrame(()=>{d.style.top='14px';l.style.opacity='1';dim.style.opacity='.45';}));});
await p.waitForTimeout(3500);
fs.writeFileSync('t1',String(Date.now()));
const v=p.video();await c.close();fs.writeFileSync('vid',await v.path());await b.close();})();
