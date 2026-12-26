import {chromium} from 'playwright'
import assert from 'node:assert/strict'
const browser=await chromium.launch({executablePath:process.env.TEST_BROWSER,headless:true})
const p=await browser.newPage({viewport:{width:1360,height:840}})
p.setDefaultTimeout(7000)
const click=name=>p.getByRole('button',{name,exact:true}).click()
try{
await p.goto('http://127.0.0.1:18444')
await p.getByLabel('管理员密码').fill(process.env.CERT_ADMIN_PASSWORD)
await click('登录')
const row=p.getByRole('row').filter({hasText:'test.example.com'})
if(process.argv[2]!=='restart'){
await click('来此加密')
await click('添加账号')
await p.getByLabel('配置名称').fill('testaccount')
await p.getByLabel('注册邮箱或手机号').fill('test@example.com')
await p.getByLabel('API Token').fill('mock')
await click('保存配置')
await row.getByText('已关闭').waitFor()
await row.getByRole('switch').click()
await p.waitForFunction(()=>document.querySelector('[role=switch]')?.getAttribute('aria-checked')==='true')
await row.getByRole('spinbutton').fill('14')
await row.getByText('保存').click()
await p.waitForResponse(r=>r.url().includes('days=14')&&r.ok())
}else{
await row.waitFor()
assert.equal(await row.getByRole('switch').getAttribute('aria-checked'),'true')
assert.equal(await row.getByRole('spinbutton').inputValue(),'14')
await row.getByRole('switch').click()
await row.getByText('已关闭').waitFor()
}
console.log("sync UI OK")
} catch(e){console.log((await p.locator('body').innerText()).slice(-390));throw e}finally{await browser.close()}
