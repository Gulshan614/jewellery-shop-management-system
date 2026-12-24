@php
    $initial=TestReceipt::state($order);
    $amount=number_format($order->amount,2);
    $store='JMS Jewellery';
    $alias='jms@demo.invalid';
@endphp
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<meta name="csrf-token" content="{{ csrf_token() }}">
<title>Sandbox checkout · JMS Jewellery</title>
<style>
*{box-sizing:border-box}body{margin:0;background:#f1f5fa;color:#101829;font:15px/1.45 -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
main{width:min(980px,94%);margin:4vh auto 0;display:grid;grid-template-columns:39% 61%;border-radius:24px;overflow:hidden;background:white;box-shadow:0 24px 54px #11213e20;border:1px solid #dde4ec}
aside{background:radial-gradient(ellipse at top left,#1b1956,transparent 55%),#040819;color:white;padding:38px 34px;display:flex;flex-direction:column;gap:32px}
.brand,.row,.apps,.clock,form,.copy{display:flex;align-items:center;gap:12px}
.logo{height:54px;width:54px;border-radius:50%;background:#ffffff15;border:1px solid #ffffff32;display:grid;place-items:center;font-weight:600;font-size:20px}
aside p{color:#a7b3ca;margin:0}aside b{font-size:20px}.price{font-weight:700;font-size:clamp(32px,4vw,46px);letter-spacing:-1.5px;overflow-wrap:anywhere}
.eyebrow{letter-spacing:1.6px;font-size:13px}.row{justify-content:space-between;padding:9px 0;text-align:left}
code{font:14px ui-monospace,monospace;overflow-wrap:anywhere}.clock{margin-top:auto}.clock b{font-size:16px}.clock p{font-size:13px}
#time{display:grid;place-items:center;width:70px;flex:none;aspect-ratio:1;border-radius:50%;border:5px solid #858df9;font:16px monospace}
section{padding:30px 36px;text-align:center;align-self:center;min-width:0}h1,h2,p{margin:0 0 8px}h1{font-size:24px;letter-spacing:-.6px}h2{font-size:16px}section p,small,footer{color:#60718a}
.badge{display:inline-block;background:#fff3d4;color:#844309;border-radius:20px;padding:5px 12px;font-weight:650;font-size:12px;margin-bottom:15px}
.qr{width:min(255px,92%);margin:18px auto;border:1px solid #dbe2ee;position:relative;border-radius:18px;padding:3px}
.qr:before,.qr:after{content:"";position:absolute;inset:-1px;border:3px solid #5447ef;border-radius:18px;clip-path:polygon(0 0,12% 0,12% 12%,0 12%,0 88%,12% 88%,12% 100%,0 100%)}
.qr:after{transform:rotate(180deg)}img{width:100%;display:block;border-radius:16px}
.apps{justify-content:center;flex-wrap:wrap;gap:8px;margin-bottom:12px}
button,input{font:inherit;border:1px solid #d2dbea;border-radius:10px;padding:10px 14px;min-width:0}
button{cursor:pointer;font-weight:600;color:#202e46;background:white}button:hover{filter:brightness(.94)}button:disabled{opacity:.5;cursor:wait}
button:focus-visible,input:focus-visible{outline:3px solid #8485eb;outline-offset:2px}
.apps button{font-size:13px;padding:6px 13px;border-radius:20px;background:#f8fafc;color:#2165c9}.apps button:nth-child(2){color:#5927ad}.apps button:nth-child(3){color:#007ca9}.apps button:nth-child(4){color:#b45309}
.copy,.box,.receipt{border-radius:14px;border:1px solid #dee5ee;text-align:left;padding:14px 17px;margin-top:14px}.copy,.receipt{background:#f8fafc;justify-content:space-between}
.copy code{display:block;font-weight:600;font-size:16px}.copy button{padding:7px 14px;font-size:14px}
form{margin:12px 0 6px}input{flex:1;font-family:monospace;font-size:17px;width:100%}form button{background:#10172b;color:white;border:0}
#note{background:#fffaed;border:1px solid #f7de91;color:#914407;padding:11px;border-radius:12px;margin:15px 0 0}
#result{min-height:480px;display:flex;flex-direction:column;justify-content:center;align-items:center;padding:12px 0}
#result h1{font-size:30px}.receipt{width:min(100%,390px);margin:24px 0}.receipt span{color:#62728b}.receipt .row+.row{border-top:1px solid #dce4ef}
.icon{width:94px;height:94px;margin:0 auto 26px;display:grid;place-items:center;border-radius:50%;background:#4ab883;color:white;font-size:50px;box-shadow:0 10px 24px #3abc832d}
.wait{background:#eff7ff;color:#347fc2;border:4px solid #cee4f8;border-top-color:#347fc2;animation:pulse 1s infinite alternate}.stop{background:#ad4f24}
@keyframes pulse{to{box-shadow:0 0 0 11px #cfe6ff77}}@media(prefers-reduced-motion:reduce){.wait{animation:none}}
footer{text-align:center;font-size:13px;margin:22px auto 30px}footer a{color:#46597a} [hidden]{display:none!important}
@media(max-width:740px){main{grid-template-columns:1fr;margin:12px auto}aside{padding:18px 22px;gap:12px}section{padding:20px 16px}.row{padding:4px 0}.price{font-size:34px}#time{width:54px;font-size:13px;border-width:3px}.clock{gap:10px}.qr{width:216px}#result{min-height:360px}h1{font-size:22px}code{font-size:12px}}
@media(min-width:640px) and (max-width:840px){
 main{grid-template-columns:39% 61%;margin:16px auto}
 aside{padding:28px 18px;gap:28px}aside .row{flex-direction:column;align-items:start;gap:3px}
 aside b{font-size:17px}.logo{width:40px;height:40px;font-size:16px}
 section{padding:20px 16px;font-size:14px}.qr{width:208px;margin:12px auto}
 .apps button{padding:5px 9px}.box,.copy{padding:12px}.clock b{font-size:14px}
 #result h1{font-size:24px}input{font-size:16px;padding:9px}
}
</style>
</head>
<body>
<main>
<aside>
<div class="brand"><span class="logo">JS</span><div><p>Paying to</p><b>{{ $store }}</b></div></div>
<div><p class="eyebrow">AMOUNT</p><div class="price">₹{{ $amount }}</div></div>
<div><div class="row"><p>Order ID</p><code>{{ $order->order_no }}</code></div>
<div class="row"><p>Test UPI ID</p><code>{{ $alias }}</code></div></div>
<div class="clock" id="clock" hidden><span id="time"></span><div><b>Complete payment in time</b><p>This test QR expires automatically.</p></div></div>
</aside>
<section>
<div class="badge">Sandbox · No real money</div>
<div id="pay" hidden>
<h1>Scan &amp; pay · UPI demo</h1>
<p>Scan with a camera for a test UTR, or choose a simulated app below.</p>
<div class="qr"><img src="{{ TestReceipt::qr($order) }}" alt="Sandbox QR containing the test reference only"></div>
<div class="apps" aria-label="Simulated UPI apps">
@foreach (['GPay','PhonePe','Paytm','BHIM'] as $wallet)
<button type="button">{{ $wallet }}</button>
@endforeach
</div>
<small>Demo only. No banking app, real UTR or PIN needed.</small>
<div class="copy"><div><small>Test UPI ID</small><code id="alias">{{ $alias }}</code></div><button id="copy" type="button">Copy</button></div>
<div class="box">
<h2><label for="utr">Already paid? Enter your test UTR</label></h2>
<small>Use the 12-digit code from this test QR. The app buttons fill it for you.</small>
<form id="submit"><input id="utr" inputmode="numeric" maxlength="12" pattern="[0-9]{12}" placeholder="12-digit test UTR" required autocomplete="off">
<button>Submit</button></form>
<small id="attempts"></small>
</div>
<p role="status" id="note">Waiting for your test reference</p>
</div>
<div id="result" aria-live="polite">
<div id="icon" class="icon wait">⋯</div>
<h1 id="heading">Checking payment status</h1>
<p id="detail"></p>
<div class="receipt" id="receipt" hidden>
<div class="row"><span>Test UTR</span><code id="ref"></code></div>
<div class="row"><span id="when">Submitted</span><b id="date"></b></div>
</div>
<p id="hint">Do not pay again.</p>
<button id="retry" hidden>Check status</button>
</div>
</section>
</main>
<footer>JMS Jewellery · UPI Gateway Sandbox<br><a href="?simulator=1">Developer simulator</a></footer>
<script nonce="{{ $csp_nonce }}">
const el=id=>document.getElementById(id),path=location.pathname;
const format=t=>new Date(t).toLocaleString('en-IN',{dateStyle:'medium',timeStyle:'short'});
let end, timer, busy=false, running=false;
function view(title,info,type='wait',reference,at){
 running=false;clearTimeout(timer);
 el('pay').hidden=el('clock').hidden=true;el('result').hidden=false;
 el('heading').textContent=title;el('detail').textContent=info;
 el('icon').className='icon '+type;el('icon').textContent=type==='wait'?'⋯':type==='stop'?'!':'✓';
 el('receipt').hidden=!reference;el('retry').hidden=true;
 el('ref').textContent=reference||'';el('date').textContent=at?format(at):'';
 el('when').textContent=type==='wait'?'Submitted':'Paid at';
 el('hint').textContent=type===''?'You can safely close this page.':'Do not pay again.';
}
function render(s){
 clearTimeout(timer);
 if(s.status==='paid' && s.paid){
  view('Payment successful','₹{{ $amount }} test payment to JMS Jewellery','',s.reference,s.paid);
  if(location.hash==='#return-to-desk'){
   el('hint').textContent='Returning to the Payment Desk…';
   timer=setTimeout(()=>{
    el('hint').textContent='Close this tab to return to the Payment Desk. Do not pay again.';
    window.close();
   },1800);
  }
  return;
 }
 if(s.status==='pending' && s.remaining>0 && s.attempts>0){
  running=true;end=Date.now()+s.remaining*1000;
  el('result').hidden=true;el('pay').hidden=el('clock').hidden=false;
  el('attempts').textContent=s.attempts+' attempts left';
  if(s.error)el('note').textContent=s.error;
  tick();timer=setTimeout(refresh,5000);return;
 }
 if(s.status==='waiting'||s.status==='review'){
  view('Verifying your payment','Waiting for the sandbox gateway.','wait',s.reference,s.submitted);
  timer=setTimeout(refresh,5000);return;
 }
 view(s.status==='failed'?'Payment failed':'Checkout expired','Return to the payment desk to check this order.','stop');
}
function tick(){
 if(!running)return;
 const n=Math.max(0,Math.ceil((end-Date.now())/1000));
 el('time').textContent=[Math.floor(n/60),n%60].map(x=>String(x).padStart(2,'0')).join(':');
 if(n===0){view('Checking expiry','Waiting for the gateway.');refresh()}
}
async function read(url,opts={}){
 const response=await fetch(path+url,{cache:'no-store',...opts});
 if(!response.ok)throw Error();
 return response.json();
}
function offline(){
 view('Status unavailable','Check your connection and refresh before trying again.','stop');
 el('retry').hidden=false;
}
async function refresh(){
 if(busy)return;
 try{const state=await read('/progress');if(!busy)render(state)}
 catch{if(!busy)offline()}
}
el('retry').onclick=refresh;
el('copy').onclick=async()=>{
 try{await navigator.clipboard.writeText(el('alias').textContent);el('copy').textContent='Copied'}
 catch{el('note').textContent='Select the test UPI ID to copy it.'}
};
for(const button of document.querySelectorAll('.apps button')){
 button.onclick=()=>{
  el('utr').value='{{ TestReceipt::reference($order) }}';
  el('note').textContent=button.textContent+' simulation · Test UTR filled. Press Submit.';
 };
}
el('submit').onsubmit=async e=>{
 e.preventDefault();if(busy)return;busy=true;
 const reference=el('utr').value;
 view('Verifying your payment','Checking the test reference with the sandbox gateway.','wait',reference,new Date());
 try{
  const [state]=await Promise.all([read('/receipt',{method:'POST',headers:{'Content-Type':'application/json','Accept':'application/json','X-CSRF-TOKEN':document.querySelector('meta[name=csrf-token]').content},body:JSON.stringify({reference})}),new Promise(done=>setTimeout(done,1400))]);
  if(state.status==='paid'){
   const confirmed=await read('/progress');
   render(confirmed);
  }else render(state);
 }catch{offline()}finally{busy=false}
};
setInterval(tick,1000);
render(@json($initial));
</script>
</body></html>
