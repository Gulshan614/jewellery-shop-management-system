const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
const base=__dirname+'/../src/main/resources/static/';
const script=fs.readFileSync(base+'personal-upi.html','utf8').split('<script>')[1].split('</script>')[0];
const elements={},getElementById=id=>elements[id]??={id,classList:{toggle(){}},reset(){},querySelector(){return {}},getContext(){return {fillRect(){}}}};
const page={document:{getElementById},window:{addEventListener(){}},location:{hash:'#admin/283'},history:{replaceState(){}},clearTimeout(){},setTimeout(fn){page.tick=fn}};
let status='PENDING',code=200,receipt;
page.fetch=async(path,opts)=>{
 const balance=path.endsWith('balance/7');
 if(path.endsWith('/verify')){receipt=JSON.parse(opts.body);status='COMPLETED'}
 return {ok:!balance||code===200,status:balance?code:200,json:async()=>balance?
  {orderId:2,total:10000,received:status==='PENDING'?0:5000,due:status==='PENDING'?10000:5000}:
  {status,amount:status==='PENDING'?10000:5000,receiver:'fixture@bank'}};
};
vm.runInNewContext(fs.readFileSync(base+'personal-qr.js','utf8'),page);
vm.runInNewContext(script,page);
(async()=>{
 const uri=new URL(page.paymentUri('fixture@bank'));
 assert.equal(uri.searchParams.has('am'),false);
 assert.equal(uri.searchParams.get('pa'),'fixture@bank');
 await page.review({paymentId:283,invoiceId:7,token:'fixture'});
 assert.equal(elements.receipt.hidden,false);
 assert.ok(elements.shopQr.width>0);
 getElementById('rrn').value='123';
 await page.tick();
 assert.equal(elements.rrn.value,'123');
 const submit=()=>elements.receipt.onsubmit({preventDefault(){}});
 elements.amount.value='5000';
 await submit();
 assert.equal(receipt,undefined);
 elements.rrn.value='012345678901';
 await submit();
 assert.deepEqual(receipt,{token:'fixture',amount:'5000',reference:'012345678901',creditChecked:true});
 assert.match(elements.balance.textContent,/Due ₹5000.00/);
 assert.equal(elements.more.hidden,false);
 assert.equal(elements.receipt.hidden,true);
 assert.equal(elements.scan.hidden,true);
 code=401;
 await page.refreshStatus();
 assert.equal(elements.login.hidden,false);
 assert.equal(elements.desk.hidden,true);
 assert.match(elements.banner.textContent,/expired/);
 console.log('Open QR, partial receipt, refresh, required reference and timeout checks passed');
})().catch(e=>{console.error(e);process.exitCode=1});
