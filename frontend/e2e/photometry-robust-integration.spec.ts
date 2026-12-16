import {expect,test} from '@playwright/test';
import type {RobustManifest,RobustResult} from '../src/photometry/robust';

/** Real Fresnel HTTP/storage/SDK path, with generated camera bytes rather than optical measurements. */
test('real backend plans six lights, reconstructs synthetic uploads and reopens their saved result',async({page},testInfo)=>{
  test.setTimeout(150_000);
  const username=process.env.E2E_USER??'user',password=process.env.E2E_PASSWORD??'user';
  let sessionId:string|undefined;
  await page.goto('/plugins/display-photometric-stereo');
  await page.getByLabel('Reconstruction method',{exact:true}).selectOption('ROBUST_SIX');
  const planResponse=page.waitForResponse(r=>r.url().endsWith('/display-photometric-stereo/robust-plan'));
  await page.getByRole('button',{name:'Prepare robust six-exposure plan',exact:true}).click();
  const plan=await (await planResponse).json() as RobustManifest;
  expect(plan.patterns).toHaveLength(6);expect(plan.method).toBe('ROBUST_SIX');
  await page.getByLabel('Input provenance',{exact:true}).selectOption('SYNTHETIC');
  for(const [index,pattern] of [...plan.patterns].reverse().entries()) {
    const encoded=await page.evaluate(({pattern,gamma,index})=>{
      const canvas=document.createElement('canvas');canvas.width=2;canvas.height=2;
      const ctx=canvas.getContext('2d')!,d=pattern.direction!;
      const linear=.02+pattern.relativeIntensity*(.1*d.x+.15*d.y+.4*d.z)+(index===0?.27:0);
      const v=Math.round(255*Math.max(0,Math.min(.95,linear))**(1/gamma));
      ctx.fillStyle=`rgb(${v},${v},${v})`;ctx.fillRect(0,0,2,2);
      return canvas.toDataURL('image/png').split(',')[1];
    },{pattern,gamma:plan.geometry.cameraGamma,index});
    await page.getByLabel('Robust exposure for '+pattern.id,{exact:true}).setInputFiles({
      name:'synthetic-'+pattern.id+'.png',mimeType:'image/png',buffer:Buffer.from(encoded,'base64')});
  }
  await expect(page.getByText('6 / 6 selected exposures mapped',{exact:true})).toBeVisible();
  await page.getByLabel('Maximum sampled pixels',{exact:true}).selectOption('256');
  await page.getByLabel('Maximum reconstruction seconds',{exact:true}).fill('60');
  await page.getByText('Saved experiments',{exact:true}).click();
  await page.getByLabel('Fresnel username',{exact:true}).fill(username);await page.getByLabel('Password',{exact:true}).fill(password);
  await page.getByRole('button',{name:'Sign in to saved experiments'}).click();
  const analysisResponse=page.waitForResponse(r=>r.url().endsWith('/robust-reconstruction'),{timeout:100_000});
  await page.getByRole('button',{name:'Save and reconstruct robust surface',exact:true}).click();
  const response=await analysisResponse;
  sessionId=new URL(response.url()).pathname.split('/')[3];
  try {
    expect(response.ok(),await response.text()).toBe(true);
    const result=await response.json() as RobustResult;
    await testInfo.attach('synthetic-robust-sdk-result',{body:Buffer.from(JSON.stringify(result,null,2)),contentType:'application/json'});
    expect(result.method).toBe('ROBUST_SIX');expect(result.sequenceId).toBe(plan.sequenceId);
    expect(result.evidenceKind).toBe('SYNTHETIC');expect(result.physicalAccuracyValidated).toBe(false);
    expect([result.width,result.height,result.sourceWidth,result.sourceHeight]).toEqual([2,2,2,2]);
    expect(Object.keys(result.sourceHashes).sort()).toEqual(plan.patterns.map(p=>p.id).sort());
    expect(Object.values(result.sourceHashes).every(hash=>/^[a-f0-9]{64}$/.test(hash))).toBe(true);
    expect(result.processedPixels).toBe(4);
    expect(result.validPixels).toBe(4);
    for(let pixel=0;pixel<4;pixel++)for(const [coefficient,truth] of [.02,.1,.15,.4].entries()) {
      expect(result.lower[coefficient][pixel]).toBeLessThanOrEqual(truth);
      expect(result.upper[coefficient][pixel]).toBeGreaterThanOrEqual(truth);
    }
    await expect(page.getByRole('heading',{name:'Robust surface reconstruction',exact:true})).toBeVisible();
    await expect(page.getByText('Synthetic input · mathematical and software test',{exact:true})).toBeVisible();
    await page.getByLabel('Robust result layer',{exact:true}).selectOption('Validity');
    await expect(page.getByLabel('Robust sampled surface map',{exact:true})).toBeVisible();
    await page.getByRole('button',{name:'Clear mapped exposures',exact:true}).click();
    await page.getByRole('button',{name:'Open saved captures',exact:true}).click();
    await expect(page.getByRole('heading',{name:'Robust surface reconstruction',exact:true})).toBeVisible();
    await expect(page.getByText('6 / 6 selected exposures mapped',{exact:true})).toBeVisible();
    await expect(page.getByLabel('Input provenance',{exact:true})).toHaveValue('SYNTHETIC');
    await expect(page.getByRole('button',{name:'Reconstruct saved robust captures',exact:true})).toHaveCount(0);
  } finally {
    if(sessionId) {
      const removed=await page.request.delete('/api/measurement-sessions/'+sessionId);
      expect(removed.ok()).toBe(true);
    }
  }
});
