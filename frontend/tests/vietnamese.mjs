import {chromium} from '@playwright/test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
const browser=await chromium.launch({channel:'msedge',headless:true});
const checks=[];
try{
 const page=await browser.newPage({viewport:{width:1440,height:1000}});
 for(const route of ['admin','employee','kiosk']){
  const response=await page.goto((process.env.AGRI_BASE_URL || 'http://127.0.0.1:8180')+'/'+route);
  assert.equal(response.status(),200);
  await page.waitForLoadState('networkidle');
  assert.equal(await page.title(),'AgriCard · Hệ thống trang trại thông minh');
  const text=await page.locator('body').innerText();
  assert(!/[\uFFFD]|[A-Za-z]\?[A-Za-z]|Ã|á»|áº/.test(text),'Corrupted Vietnamese on '+route);
  checks.push({route,status:'PASS',title:await page.title()});
 }
 await page.goto((process.env.AGRI_BASE_URL || 'http://127.0.0.1:8180')+'/admin');
 await page.getByPlaceholder('admin',{exact:true}).fill('admin');
 await page.locator('input[type=password]').fill('AgriAdmin@2026');
 await page.getByRole('button',{name:'Đăng nhập',exact:true}).click();
 await page.getByRole('button',{name:'Thẻ đã cấp',exact:false}).click();
 await page.waitForTimeout(1200);
 await page.screenshot({path:'../test-results/10-ai-card-photos.png',fullPage:true});
 checks.push({route:'admin/cards',status:'PASS'});
 fs.writeFileSync('../test-results/vietnamese-report.json',JSON.stringify({status:'PASS',checks},null,2));
 console.log('PASS Vietnamese title and UI on admin, employee, kiosk');
}finally{await browser.close();}
