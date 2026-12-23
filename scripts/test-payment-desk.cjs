// Run with Playwright and Chrome on the local saved sandbox only.
const {chromium}=require('playwright');
const fs=require('node:fs'), assert=require('node:assert/strict');
const cfg=Object.fromEntries(fs.readFileSync(__dirname+'/../src/test/resources/application-gateway-sandbox.properties','utf8')
 .split(/\r?\n/).filter(s=>s.startsWith('INITIAL_ADMIN_')).map(s=>s.split(/=(.*)/)));
(async()=>{
 const browser=await chromium.launch({channel:'chrome',headless:true});
 const p=await browser.newPage();
 p.setDefaultTimeout(6500);
 p.on('dialog',d=>d.accept());
 p.on('pageerror',e=>console.log(e.message));
 p.on('response',r=>{if(r.status()>=400)console.log(new URL(r.url()).pathname,r.status())});
 try{
 await p.goto('http://127.0.0.1:8084/gateway.html');
 await p.fill('#email',cfg.INITIAL_ADMIN_EMAIL);await p.fill('#pwd',cfg.INITIAL_ADMIN_PASSWORD);
 await p.click('#login button');
 const phone='9'+String(Date.now()).slice(-9);
 await p.click('#addCustomer');
 for(const [name,value] of Object.entries({name:'Meera Demo',phone,email:'meera'+phone+'@example.test',address:'Sandbox'}))
  await p.fill('#customerForm [name='+name+']',value);
 await p.click('#customerForm button:first-child');
 await p.locator('article').filter({hasText:phone}).getByText('+ Create order',{exact:true}).click();
 console.log('Customer created',phone);
 await p.fill('#qty','2');await p.fill('#rate','5000');await p.fill('#making','50');await p.fill('#discount','100');
 await p.click('#review');
 await p.getByRole('button',{name:'Create order',exact:true}).waitFor();
 assert.match(await p.innerText('#quote'),/10,300/);
 await p.click('#review');
 await p.getByText(/Confirm & bill/).click();
 await p.getByText('Download invoice').waitFor();
 console.log('Order confirmed and invoice generated');
 async function download(){
  const [file]=await Promise.all([p.waitForEvent('download'),p.getByText('Download invoice').click()]);
  assert.match(file.suggestedFilename(),/^INV-.*\.html$/);
  const html=fs.readFileSync(await file.path(),'utf8');
  assert(html.includes(file.suggestedFilename().slice(0,-5)));return html;
 }
 await download();
 await p.getByText(/Collect ₹/).click();await p.fill('#amount','4000');
 assert.match(await p.innerText('#afterPayment'),/6,300/);
 await p.click('#make');
 const [tab]=await Promise.all([p.waitForEvent('popup'),p.click('#pay')]);
 await tab.waitForURL(/^http:\/\/127\.0\.0\.1:8090\/sandbox\/pay\/TST/);
 assert.equal(await tab.evaluate(()=>window.opener===null),true);
 await tab.getByText('PhonePe',{exact:true}).click();
 await tab.click('#submit button');
 await tab.getByText('Payment successful').waitFor();
 await tab.waitForEvent('close',{timeout:6000});
 await p.getByText('PARTIALLY_PAID',{exact:true}).waitFor();
 assert.equal(await p.innerText('#payment'),'COMPLETED');
 await p.getByText(/Received .*4,000.*Due .*6,300/).waitFor();
 await p.click('#next');
 await p.fill('#query',phone);await p.click('#lookup button:first-of-type');
 await p.locator('article').filter({hasText:phone}).getByRole('button',{name:'Payment history',exact:true}).click();
 await p.getByText(/COMPLETED.*4,000/).waitFor();
 assert.match(await p.innerText('.metrics'),/6,300/);
 assert.match(await download(),/6300\.00/);
 console.log('Partial payment, mobile lookup, history and updated download passed');
 }catch(e){console.error(e.message.slice(0,340),await p.locator('#error').textContent({timeout:500}).catch(()=>''));process.exitCode=1}
 finally{await browser.close()}
})();
