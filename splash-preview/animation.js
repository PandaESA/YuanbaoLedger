/* Shared offline splash for the standalone preview and Android startup. */
(() => {
  'use strict';
  const WIDTH = 941, HEIGHT = 1672, DURATION = 5200;
  const LANDING_START = 1100, LANDING_END = 1900;
  const NS = 'http://www.w3.org/2000/svg';
  const ASSETS = {
    sky:'assets/scene/07-sky-background.png',
    sun:'assets/scene/06-sun.png',
    left:'assets/scene/02-left-mountains-mist.png',
    right:'assets/scene/03-right-mountains-mist.png',
    foreground:'assets/scene/01-tray-water-coins.png',
    ingot:'assets/scene/08-yuanbao.png',
    blossom:'assets/scene/04-flowering-branch.png',
    petals:'assets/scene/05-falling-petals.png'
  };
  const $ = id => document.getElementById(id);
  const scene = $('scene'), root = $('layers');
  const params = new URLSearchParams(location.search);
  const appMode=params.get('app')==='1';
  if(appMode)document.body.classList.add('app-mode');
  let notifyComplete=false;
  const nativeEvent = name => {
    if(appMode&&window.YuanbaoNative&&typeof window.YuanbaoNative[name]==='function')window.YuanbaoNative[name]();
  };
  const clamp = (v,a=0,b=1) => Math.min(b,Math.max(a,v));
  const progress = (t,a,b) => clamp((t-a)/(b-a));
  const ease = v => 1-Math.pow(1-v,3);
  const smooth = v => v*v*(3-2*v);
  const svg = (tag,attrs={}) => {
    const node=document.createElementNS(NS,tag);
    for(const [key,value] of Object.entries(attrs)) node.setAttribute(key,String(value));
    return node;
  };
  const setAttribute = (node,name,value) => {
    if(node.getAttribute(name)!==String(value))node.setAttribute(name,String(value));
  };

  // The new PNGs share the source canvas and every layer returns to that position.
  // Offsets are in the reference image's pixels.
  const specs = [
    {id:'sky',start:1450,end:2380,y:45,scale:1.04,fade:.9,asset:'sky'},
    {id:'sun',start:1480,end:2340,y:150,scale:.85,asset:'sun'},
    {id:'mountain-left',start:1810,end:2800,x:-280,y:65,scale:1.035,asset:'left'},
    {id:'mountain-right',start:1970,end:2940,x:280,y:95,scale:1.045,asset:'right'},
    {id:'foreground',start:LANDING_START,end:LANDING_END,y:350,easing:smooth,asset:'foreground'},
    {id:'ingot',kind:'ingot',start:250,end:LANDING_START,asset:'ingot'},
    {id:'blossom',start:2670,end:3600,x:270,y:-170,scale:1.025,asset:'blossom'},
    {id:'petals',start:3260,end:4200,x:58,y:-125,rotate:5,asset:'petals'}
  ];
  const contactShadow=svg('ellipse',{id:'ingot-shadow',cx:486,cy:1239,rx:165,ry:19,fill:'url(#contact-shadow)',opacity:0,'aria-hidden':true});
  const layers=specs.map(spec=>{
    const g=svg('g',{id:`layer-${spec.id}`,opacity:0,'aria-hidden':true});
    g.append(svg('image',{href:ASSETS[spec.asset],width:WIDTH,height:HEIGHT}));
    if(spec.asset==='foreground')g.append(contactShadow);
    root.append(g);return {...spec,node:g};
  });
  const steps=[...document.querySelectorAll('[data-seek]')];
  const stages=[{at:0,label:'元宝渐显'},{at:LANDING_START,label:'元宝归位'},{at:LANDING_END,label:'山水推进'},{at:2650,label:'花枝入画'},{at:4200,label:'定格山水'}];
  let current=0,playing=false,ready=false,raf=0,last=0,rate=1,activeStage=-1,controlsTimer=0;
  let reduced=matchMedia('(prefers-reduced-motion: reduce)').matches;

  function render(time) {
    current=clamp(time,0,DURATION);
    for(const layer of layers) {
      const p=(layer.easing||ease)(progress(current,layer.start,layer.end));
      const opacity=smooth(progress(current,layer.start,layer.start+(layer.end-layer.start)*(layer.fade||.55)));
      let x=(layer.x||0)*(1-p),y=(layer.y||0)*(1-p),scale=1+((layer.scale||1)-1)*(1-p),rotation=(layer.rotate||0)*(1-p);
      if(layer.kind==='ingot') {
        // The cutout remains on the full reference canvas. Center first, then descend.
        y=-286*(1-smooth(progress(current,LANDING_START,LANDING_END)));
        scale=.96+.04*p;
      }
      setAttribute(layer.node,'opacity',opacity.toFixed(4));
      setAttribute(layer.node,'transform',`translate(${x.toFixed(2)} ${y.toFixed(2)}) translate(487 1080) scale(${scale.toFixed(5)}) rotate(${rotation.toFixed(3)}) translate(-487 -1080)`);
    }
    const flare=smooth(progress(current,3570,3750))*(1-smooth(progress(current,3890,4180)));
    setAttribute($('flare'),'opacity',flare.toFixed(4));
    setAttribute(contactShadow,'opacity',smooth(progress(current,LANDING_END-120,LANDING_END)).toFixed(4));
    $('timeline').value=String(current);
    $('timeline').style.setProperty('--progress',`${current/DURATION*100}%`);
    $('timeline').setAttribute('aria-valuetext',`${(current/1000).toFixed(2)} 秒`);
    $('elapsed').value=(current/1000).toFixed(2);
    let stage=0;
    for(let index=1;index<stages.length;index++)if(current>=stages[index].at)stage=index;
    if(stage!==activeStage) {
      activeStage=stage;$('phase-label').textContent=stages[stage].label;
      steps.forEach((button,index)=>{button.classList.toggle('active',index===stage);button.setAttribute('aria-current',index===stage?'step':'false');});
    }
    if(current>=DURATION && playing && (appMode||!$('loop').checked)) {
      setPlaying(false);
      if(appMode&&!notifyComplete){notifyComplete=true;requestAnimationFrame(()=>nativeEvent('finished'));}
    }
  }
  function updateButton() {
    $('play-icon').textContent=playing?'Ⅱ':'▶';
    $('play-label').textContent=playing?'暂停':current>=DURATION?'再看一次':'播放';
    $('play').setAttribute('aria-label',playing?'暂停动画':current>=DURATION?'重新播放动画':'播放动画');
  }
  function setPlaying(value) {
    if(!ready)return;
    playing=value;cancelAnimationFrame(raf);last=0;updateButton();
    if(playing)raf=requestAnimationFrame(tick);
  }
  function tick(now) {
    if(!playing)return;
    if(last) {
      const next=current+(now-last)*rate;
      if(next>DURATION && $('loop').checked)render(next%DURATION);
      else render(next);
    } else if(appMode)nativeEvent('started');
    last=now;if(playing)raf=requestAnimationFrame(tick);
  }
  function replay() {if(!ready)return;render(0);setPlaying(true);}
  function toggle() {if(!ready)return;if(!playing&&current>=DURATION)render(0);setPlaying(!playing);}
  function seek(ms) {setPlaying(false);render(ms);updateButton();}
  if(appMode)window.YuanbaoStartup={
    playFrom:ms=>{if(!ready)return;render(reduced?DURATION:clamp(Number(ms)||0,0,DURATION));setPlaying(true);},
    pause:()=>setPlaying(false)
  };
  function clean(value) {
    document.body.classList.toggle('clean-mode',value);
    const ratio=innerWidth/innerHeight;
    scene.setAttribute('preserveAspectRatio',value&&ratio>.43&&ratio<.75?'xMidYMid slice':'xMidYMid meet');
    if(value)$('viewport').focus({preventScroll:true});
  }
  $('viewport').addEventListener('pointerdown',()=>{
    if(!document.body.classList.contains('clean-mode'))return;
    clearTimeout(controlsTimer);$('viewport').classList.add('show-controls');
    controlsTimer=setTimeout(()=>$('viewport').classList.remove('show-controls'),1600);
  });
  $('play').addEventListener('click',toggle);
  $('replay').addEventListener('click',replay);
  $('timeline').addEventListener('input',event=>seek(Number(event.target.value)));
  $('speed').addEventListener('change',event=>{rate=Number(event.target.value);});
  $('loop').addEventListener('change',()=>{if($('loop').checked&&current>=DURATION)replay();});
  $('clean').addEventListener('click',()=>{clean(true);replay();});
  $('exit-clean').addEventListener('click',()=>clean(false));
  steps.forEach(button=>button.addEventListener('click',()=>seek(Number(button.dataset.seek))));
  document.addEventListener('keydown',event=>{
    if(event.key==='Escape'){clean(false);return;}
    if(event.target.matches('input,select,button'))return;
    if(event.code==='Space'){event.preventDefault();toggle();}
    if(event.key==='ArrowRight'||event.key==='ArrowLeft'){event.preventDefault();seek(current+(event.key==='ArrowRight'?50:-50));}
  });
  document.addEventListener('visibilitychange',()=>{if(document.hidden)last=0;});
  window.addEventListener('resize',()=>{if(document.body.classList.contains('clean-mode'))clean(true);});
  const motionPreference=matchMedia('(prefers-reduced-motion: reduce)');
  const onMotionChange=event=>{reduced=event.matches;if(reduced){if(appMode){render(DURATION);setPlaying(true);}else seek(DURATION);}};
  if(motionPreference.addEventListener)motionPreference.addEventListener('change',onMotionChange);
  else motionPreference.addListener(onMotionChange);
  if(appMode||params.get('clean')==='1'||document.body.dataset.clean==='1')clean(true);
  render(0);
  Promise.all(Object.values(ASSETS).map(src=>new Promise((resolve,reject)=>{
    const img=new Image();img.onload=()=>{if(img.decode)img.decode().then(resolve,reject);else resolve();};img.onerror=()=>reject(new Error(`无法加载素材：${src}`));img.src=src;
  }))).then(()=>{
    ready=true;$('load-state').classList.add('hidden');$('play').disabled=false;$('replay').disabled=false;
    if(appMode)nativeEvent('ready');
    else if(params.has('t'))seek(Number(params.get('t'))||0);
    else if(reduced)seek(DURATION);
    else if(params.get('autoplay')==='0')seek(0);
    else replay();
  }).catch(error=>{
    $('load-state').textContent=`画面准备失败，请保持 assets 文件夹与 HTML 在同一目录。${error.message}`;
    console.error(error);
    nativeEvent('failed');
  });
})();
