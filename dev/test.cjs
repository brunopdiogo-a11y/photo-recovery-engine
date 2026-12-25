// node dev/test.cjs — nenhuma dependência externa ou foto pessoal.
const assert=require('node:assert/strict');
const html=require('node:fs').readFileSync(__dirname+'/../index.html','utf8');
const scripts=[...html.matchAll(/<script[^>]*>([\s\S]*?)<\/script>/g)];
const run=new Function('postMessage',scripts[0][1]+';return process')(()=>{});
new Function(scripts[1][1]);
const w=810,h=320,src=new Uint8ClampedArray(4*w*h),protect=new Uint8Array(w*h);
const opt={sharp:.78,texture:.50,micro:.42,halo:.86,strength:1,focusOnly:true,noise:0,
  light:0,balance:0,range:0,high:0,color:0};
const faces=[{x:.5,y:.5,s:.17,lift:.7}];
for(let i=0;i<w*h;i++){
  const x=i%w,y=i/w|0;
  const t=x<150?111:Math.round(118+76*Math.tanh(Math.sin((x+.12*y)/10)*5));
  src.set([t,t+5,t-3,255],4*i);
  if(x>=680&&x<723)protect[i]=255;
}
const test=(params={},p=null,step=704)=>run(src,w,h,p,null,{...opt,...params},'day',step,faces);
const a=test(),b=test({},null,1600);
assert(a.report.localAI.changedPixels>0);
assert(a.report.localAI.evaluatedPixels<=w*h);
assert(!test({strength:0}).report.localAI.enabled);
assert.deepEqual(test({sharp:0,texture:0,micro:0}).out,src);
const blocked=test({lockFaces:true,focusOnly:false,noise:.43,light:.46,range:.66,balance:.66,color:.35,high:.57},protect);
let before=0,after=0;
for(let i=0;i<w*h;i++){
  const x=i%w,y=i/w|0,j=4*i;
  assert.equal(a.out[j+1]-a.out[j],5);
  assert.equal(a.out[j]-a.out[j+2],3);
  assert(Math.abs(a.out[j]-b.out[j])<=1);
  assert(Math.abs(a.out[j]-src[j])<=16);
  if(x<110)assert.equal(a.out[j],src[j]);
  if(protect[i]||Math.hypot(x-w*.5,y-h*.5)<60)
    for(let k=0;k<4;k++)assert.equal(blocked.out[j+k],src[j+k]);
  if(x>180&&x<w-1){
    before+=(src[j]-src[j+4])**2;
    after+=(a.out[j]-a.out[j+4])**2;
  }
}
assert(after>before);
console.log('OK: contraste, cores, limites, máscaras, rostos, blocos e controles.');
// A intensidade precisa atuar na região de retrato, inclusive com fundo nítido.
const soft=test({strength:.65}),strong=test({strength:1.28});
let low=0,high=0;
for(let y=122;y<198;y++)for(let x=367;x<443;x++){
  const i=4*(y*w+x);
  low+=Math.abs(soft.out[i]-src[i]);
  high+=Math.abs(strong.out[i]-src[i]);
}
assert(high>low*1.15);
const locked=test({strength:1.28,lockFaces:true});
for(let y=122;y<198;y++)for(let x=367;x<443;x++){
  const i=4*(y*w+x);
  for(let c=0;c<4;c++)assert.equal(locked.out[i+c],src[i+c]);
}
console.log('OK: intensidade e proteção do rosto.');
