import {readFile} from 'node:fs/promises';
import {createHash} from 'node:crypto';
import {expect,test,type Page} from '@playwright/test';
import {defaults,pluginId} from '../src/photometry/data';
import {robustManifest,robustResult,type RobustManifest,type RobustResult} from '../src/photometry/robust';
import {captureSequence,type CameraSession} from '../src/photometry/cameraSequence';

const selectedIds=['inner-1','inner-3','inner-4','outer-1','outer-3','outer-4'];
const hash=(bytes:Buffer)=>createHash('sha256').update(bytes).digest('hex');

/** These browser fixtures exercise the application; they are synthetic, never optical evidence. */
async function mockEditor(page:Page) {
  const directory='../optics-core/src/main/resources/fresnel/plugins/'+pluginId+'/';
  const parameterSchema=JSON.parse(await readFile(directory+'parameters-v1.schema.json','utf8'));
  const uiSchema=JSON.parse(await readFile(directory+'ui-v1.json','utf8'));
  await page.route('**/api/plugins',route=>route.fulfill({json:[{id:pluginId,displayName:'Surface scanner'}]}));
  await page.route('**/api/plugins/'+pluginId+'/schema',route=>route.fulfill({json:{pluginId,
    parameterSchemaVersion:1,editorMode:'SCHEMA_WITH_EXTENSIONS',parameterSchema,uiSchema,defaults,capabilities:[]}}));
  await page.route('**/api/plugins/'+pluginId+'/parameters/validate',route=>route.fulfill({json:{pluginId,
    parameterSchemaVersion:1,valid:true,normalizedParameters:route.request().postDataJSON(),errors:[]}}));
  await page.route('**/api/capture-providers',route=>route.fulfill({json:{state:'NOT_CONFIGURED',providers:[]}}));
}

test('surface scanner exposes an integrated robust six-exposure workflow',async({page})=>{
  await mockEditor(page);
  await page.goto('/plugins/'+pluginId);
  await page.getByLabel('Reconstruction method',{exact:true}).selectOption('ROBUST_SIX');
  await expect(page.getByRole('button',{name:'Prepare robust six-exposure plan',exact:true})).toBeEnabled();
  await expect(page.getByText('Exact reconstruction uses a bounded sampled preview.',{exact:false})).toBeVisible();
  await expect(page.getByRole('button',{name:'Prepare illumination sequence',exact:true})).toHaveCount(0);
});

async function planFixture(page:Page) {
  const {width,height}=page.viewportSize()!;
  const png=Buffer.from(await page.evaluate(({width,height})=>{
    const canvas=document.createElement('canvas');canvas.width=width;canvas.height=height;
    const ctx=canvas.getContext('2d')!;ctx.fillStyle='#808080';ctx.fillRect(0,0,width,height);
    return canvas.toDataURL('image/png').split(',')[1];
  },{width,height}),'base64');
  const prefix=Buffer.from('FRESNEL-PATTERN-RGB8-V1\0'),dimensions=Buffer.alloc(8);
  dimensions.writeUInt32BE(width);dimensions.writeUInt32BE(height,4);
  const pixelSha256=hash(Buffer.concat([prefix,dimensions,Buffer.alloc(3*width*height,128)]));
  let manifest:RobustManifest;
  await page.route('**/display-photometric-stereo/robust-plan',route=>{
    manifest={method:'ROBUST_SIX',algorithmVersion:'synthetic-ui-fixture',sequenceId:'robust-fixture',coordinateSystem:'test',
      geometry:{...route.request().postDataJSON(),widthPx:width,heightPx:height,settleDelayMs:0},conditionNumber:20,
      worstInverseInfinityNorm:'1234/100',sdkVersion:'0.5.5',subsets:28,robust:24,
      patterns:selectedIds.map((id,i)=>({id,role:'DIRECTIONAL_LIGHT',screenXmm:i,screenYmm:i,diameterMm:10,
        direction:{x:(i-3)/10,y:.1,z:.9},relativeIntensity:1,pixelSha256}))};
    return route.fulfill({json:manifest});
  });
  await page.route('**/display-photometric-stereo/robust-patterns/*',route=>route.fulfill({body:png,contentType:'image/png'}));
  return {png,manifest:()=>manifest};
}

function solvedFixture(manifest:RobustManifest):RobustResult {
  return {method:'ROBUST_SIX',sequenceId:manifest.sequenceId,sdkVersion:'0.5.5',evidenceKind:'SYNTHETIC',
    physicalAccuracyValidated:false,width:4,height:1,sourceWidth:400,sourceHeight:100,sampleStep:100,epsilon:.002,
    lower:[[.019,0,.01,0],[.09,0,-.2,0],[.19,0,-.2,0],[.39,0,-.2,0]],
    upper:[[.021,0,.2,0],[.11,0,.2,0],[.21,0,.2,0],[.41,0,.2,0]],
    normals:[.2,.4,.89,0,0,0,0,0,0,0,0,0],albedo:[.46,0,0,0],ambient:[.02,0,0,0],uncertainty:[.01,0,.2,0],
    outlierMask:[2,0,0,0],suspectMask:[2,0,0,0],status:['VALID','MODEL_MISMATCH','AMBIGUOUS','TIME_LIMIT'],
    validPixels:1,processedPixels:3,work:1234,elapsedMillis:20,termination:'TIME_LIMIT',sourceHashes:{},patternIds:manifest.patterns.map(p=>p.id)};
}

test('validates restored plan identity and never accepts incompatible result arrays',()=>{
  const plan={method:'ROBUST_SIX',sequenceId:'fixture',patterns:selectedIds.map(id=>({id,role:'DIRECTIONAL_LIGHT',direction:{x:0,y:0,z:1}}))} as RobustManifest;
  expect(robustManifest(plan)).toBe(plan);
  expect(()=>robustManifest({...plan,patterns:[...plan.patterns.slice(0,5),plan.patterns[0]]})).toThrow('six distinct');
  const result=solvedFixture(plan);
  expect(robustResult(result,plan)).toBe(result);
  expect(()=>robustResult({...result,sequenceId:'different'},plan)).toThrow('does not match');
  expect(()=>robustResult({...result,status:['VALID']},plan)).toThrow('does not match');
  expect(()=>robustResult({...result,outlierMask:[64,0,0,0]},plan)).toThrow('invalid');
  expect(()=>robustResult({...result,lower:[[1,0,0,0],...result.lower.slice(1)]},plan)).toThrow('invalid');
});

test('maps six explicit IDs, saves provenance, displays model masks and restores the saved result',async({page})=>{
  await mockEditor(page);await page.goto('/plugins/'+pluginId);
  const fixture=await planFixture(page),errors:string[]=[];page.on('pageerror',e=>errors.push(e.message));
  type Asset={sha256:string;byteLength:number;mediaType:string};
  type Saved={id:string;pluginId:string;parameters:Record<string,unknown>;steps:string[];assets:Record<string,Asset>;state:string;created:string;analysisAttempt?:string};
  let saved:Saved|undefined;const bytes=new Map<string,Buffer>();const uploads:string[]=[];
  let releaseFirstUpload:(()=>void)|undefined;
  await page.route('**/api/measurement-sessions{,/**}',async route=>{
    const url=new URL(route.request().url()),path=url.pathname.slice('/api/measurement-sessions'.length),method=route.request().method();
    if(path===''&&method==='GET')return route.fulfill({json:saved?[saved]:[]});
    if(path.endsWith('/robust-reconstruction')) {
      const request=route.request().postDataJSON();expect(request.epsilon).toBe(.002);expect(request.maxPixels).toBe(256);
      expect(saved!.parameters.evidenceKind).toBe('SYNTHETIC');
      expect(saved!.parameters.roi).toEqual({left:.1,top:0,right:1,bottom:1});
      const result={...solvedFixture(fixture.manifest()),sourceHashes:Object.fromEntries(Object.entries(saved!.assets).map(([id,a])=>[id,a.sha256]))};
      const body=Buffer.from(JSON.stringify(result));bytes.set('result',body);
      saved!.assets.result={sha256:hash(body),byteLength:body.length,mediaType:'application/json'};saved!.state='COMPLETED';saved!.analysisAttempt=request.attemptId;
      return route.fulfill({json:result});
    }
    if(path.includes('/assets/')) {
      const id=path.split('/assets/')[1];
      if(method==='PUT') {
        const body=route.request().postDataBuffer()!;expect(route.request().headers()['x-content-sha256']).toBe(hash(body));
        saved!.assets[id]={sha256:hash(body),byteLength:body.length,mediaType:'image/png'};bytes.set(id,body);uploads.push(id);
        if(id===selectedIds[0])await new Promise<void>(resolve=>{releaseFirstUpload=resolve;});
        return route.fulfill({json:saved});
      }
      return route.fulfill({body:bytes.get(id)!,contentType:id==='result'?'application/json':'image/png'});
    }
    if(method==='PUT') {
      const input=route.request().postDataJSON();
      saved={...input,id:path.split('/')[1],state:'CAPTURING',created:new Date().toISOString(),assets:{}};
      expect(saved!.steps).toEqual(selectedIds);return route.fulfill({json:saved});
    }
    if(method==='GET')return route.fulfill({json:saved});
    return route.fulfill({status:404});
  });
  await page.getByLabel('Reconstruction method',{exact:true}).selectOption('ROBUST_SIX');
  await page.getByRole('button',{name:'Prepare robust six-exposure plan',exact:true}).click();
  await page.getByLabel('Input provenance',{exact:true}).selectOption('SYNTHETIC');
  for(const id of [...selectedIds].reverse())await page.getByLabel('Robust exposure for '+id,{exact:true}).setInputFiles({name:id+'.png',mimeType:'image/png',buffer:fixture.png});
  await expect(page.getByText('6 / 6 selected exposures mapped',{exact:true})).toBeVisible();
  await page.getByLabel('Inlier intensity error bound ε').fill('.002');
  await page.getByLabel('Maximum sampled pixels',{exact:true}).selectOption('256');
  await page.getByLabel('Robust region left (%)',{exact:true}).fill('10');
  await page.getByText('Saved experiments',{exact:true}).click();
  await page.getByLabel('Fresnel username',{exact:true}).fill('operator');await page.getByLabel('Password',{exact:true}).fill('fixture');
  await page.getByRole('button',{name:'Sign in to saved experiments'}).click();
  await page.getByRole('button',{name:'Save and reconstruct robust surface',exact:true}).click();
  await expect.poll(()=>Boolean(releaseFirstUpload)).toBe(true);
  await expect(page.getByLabel('Reconstruction method',{exact:true})).toBeDisabled();
  releaseFirstUpload!();
  await expect(page.getByRole('heading',{name:'Robust surface reconstruction',exact:true})).toBeVisible();
  expect(uploads).toEqual(selectedIds);
  await expect(page.getByText('Synthetic input · mathematical and software test',{exact:true})).toBeVisible();
  await expect(page.getByText('1 of 4 sampled pixels are valid; 3 processed. Termination: TIME_LIMIT.',{exact:true})).toBeVisible();
  await page.setViewportSize({width:1280,height:180});
  const map=page.getByLabel('Robust sampled surface map',{exact:true});await map.scrollIntoViewIfNeeded();
  const box=await map.boundingBox();expect(box!.width/box!.height).toBeCloseTo(4,4);
  await map.click({position:{x:box!.width*.625,y:box!.height*.5}});
  await expect(page.getByLabel('Sample column',{exact:true})).toHaveValue('2');
  await page.setViewportSize({width:1280,height:720});
  await page.getByLabel('Robust result layer',{exact:true}).selectOption('Definite outliers');
  await expect(page.getByText('inner-3 · 1 samples',{exact:true})).toBeVisible();
  await page.getByLabel('Sample column',{exact:true}).fill('2');
  await expect(page.getByText('The coefficient enclosure is ambiguous. A unique surface normal is not supported.',{exact:true})).toBeVisible();
  await page.getByLabel('Sample column',{exact:true}).fill('1');
  await expect(page.getByText('No accepted coefficient or normal is displayed for this sample.',{exact:true})).toBeVisible();
  await expect(page.getByRole('button',{name:'Reconstruct saved robust captures',exact:true})).toHaveCount(0);
  await page.getByRole('button',{name:'Clear mapped exposures',exact:true}).click();
  await expect(page.getByRole('heading',{name:'Robust surface reconstruction',exact:true})).toHaveCount(0);
  await page.getByRole('button',{name:'Open saved captures',exact:true}).click();
  await expect(page.getByRole('heading',{name:'Robust surface reconstruction',exact:true})).toBeVisible();
  await expect.poll(()=>page.getByLabel('Inlier intensity error bound ε').evaluate((input:HTMLInputElement)=>input.valueAsNumber)).toBe(.002);
  await expect(page.getByLabel('Robust region left (%)',{exact:true})).toHaveValue('10');
  const substituted=JSON.parse(bytes.get('result')!.toString());substituted.sourceHashes[selectedIds[0]]='0'.repeat(64);
  const wrongBytes=Buffer.from(JSON.stringify(substituted));bytes.set('result',wrongBytes);
  saved!.assets.result={sha256:hash(wrongBytes),byteLength:wrongBytes.length,mediaType:'application/json'};
  await page.getByRole('button',{name:'Open saved captures',exact:true}).click();
  await expect(page.getByText('The reconstruction source hashes do not match these six camera images.',{exact:true})).toBeVisible();
  await expect(page.getByRole('heading',{name:'Robust surface reconstruction',exact:true})).toHaveCount(0);
  expect(errors).toEqual([]);
});

test('robust synchronized camera uses only selected lights and keeps the existing trigger acceptance guard',async({page})=>{
  await mockEditor(page);await page.goto('/plugins/'+pluginId);const fixture=await planFixture(page);
  const events:string[]=[];let current:CameraSession;
  await page.route('**/api/experiments/photometry-captures{,/**}',async route=>{
    const path=new URL(route.request().url()).pathname,method=route.request().method();
    if(path.endsWith('/cameras'))return route.fulfill({json:[{id:'mock',name:'Synthetic Photographer'}]});
    if(method==='GET')return route.fulfill({json:[]});
    if(method==='PUT') {
      const input=route.request().postDataJSON();expect(input.method).toBe('ROBUST_SIX');expect(input.evidenceKind).toBe('SYNTHETIC');
      current={id:path.split('/').at(-1)!,archiveId:'archive',sequenceId:fixture.manifest().sequenceId,state:'READY',nextStep:selectedIds[0],pendingStep:null,acceptedSteps:[]};
      return route.fulfill({json:current});
    }
    const [step,phase]=path.split('/steps/')[1].split('/');events.push(phase+' '+step);
    expect(step).toBe(selectedIds[current.acceptedSteps.length]);
    expect(await page.evaluate(()=>document.fullscreenElement?.getAttribute('aria-label'))).toBe('Synchronized illumination');
    expect(route.request().postDataJSON().pixelSha256).toBe(fixture.manifest().patterns[current.acceptedSteps.length].pixelSha256);
    if(phase==='trigger')current={...current,state:'AWAITING_ACCEPTANCE',pendingStep:step};
    else {const acceptedSteps=[...current.acceptedSteps,step];current={...current,acceptedSteps,pendingStep:null,nextStep:selectedIds[acceptedSteps.length]??null,state:acceptedSteps.length===6?'COMPLETED':'READY'};}
    return route.fulfill({json:current});
  });
  await page.getByLabel('Reconstruction method',{exact:true}).selectOption('ROBUST_SIX');
  await page.getByRole('button',{name:'Prepare robust six-exposure plan',exact:true}).click();
  await page.getByLabel('Input provenance',{exact:true}).selectOption('SYNTHETIC');
  await page.getByText('Synchronized Photographer capture',{exact:true}).click();
  await page.getByLabel('Operator username').fill('operator');await page.getByLabel('Operator password').fill('fixture');
  await page.getByRole('button',{name:'Connect camera provider'}).click();await page.getByRole('button',{name:'Prepare camera capture'}).click();
  await page.getByRole('button',{name:'Run camera sequence full screen'}).click();
  await expect(page.getByText('COMPLETED · 6 / 6 exposures accepted',{exact:true})).toBeVisible();
  expect(events).toEqual(selectedIds.flatMap(id=>['trigger '+id,'accept '+id]));
  let intact=true;const triggered:string[]=[];
  await expect(captureSequence(fixture.manifest(),{id:'c',archiveId:'a',sequenceId:fixture.manifest().sequenceId,state:'READY',nextStep:selectedIds[0],pendingStep:null,acceptedSteps:[]},{
    continuous:()=>intact,stageAndSettle:async()=>{},updated:()=>{},advance:async(id,phase)=>{triggered.push(phase);intact=false;return {id:'c',archiveId:'a',sequenceId:fixture.manifest().sequenceId,state:'AWAITING_ACCEPTANCE',nextStep:id,pendingStep:id,acceptedSteps:[]};},
  })).rejects.toThrow('continuity');expect(triggered).toEqual(['trigger']);
});

test('cancels the exact server run while preserving mapped sources for retry',async({page})=>{
  await mockEditor(page);await page.goto('/plugins/'+pluginId);const fixture=await planFixture(page);
  let saved:Record<string,unknown>|undefined,finish:(()=>void)|undefined,cancelled=false;
  await page.route('**/api/measurement-sessions{,/**}',async route=>{
    const path=new URL(route.request().url()).pathname.slice('/api/measurement-sessions'.length),method=route.request().method();
    if(path===''&&method==='GET')return route.fulfill({json:saved?[saved]:[]});
    if(path.endsWith('/robust-reconstruction')) {
      await new Promise<void>(resolve=>{finish=resolve;});
      return route.fulfill({status:409,json:{detail:'Reconstruction was cancelled; no completed result was saved'}});
    }
    if(path.includes('/analysis/')&&method==='DELETE') {cancelled=true;finish?.();return route.fulfill({json:{...saved,state:'ANALYSIS_CANCELLED'}});}
    if(path.includes('/assets/')&&method==='PUT') {
      const id=path.split('/assets/')[1],body=route.request().postDataBuffer()!;
      (saved!.assets as Record<string,unknown>)[id]={sha256:hash(body),byteLength:body.length,mediaType:'image/png'};
      return route.fulfill({json:saved});
    }
    if(method==='PUT') {saved={...route.request().postDataJSON(),id:path.split('/')[1],assets:{},state:'CAPTURING',created:new Date().toISOString()};return route.fulfill({json:saved});}
    return route.fulfill({json:saved});
  });
  await page.getByLabel('Reconstruction method',{exact:true}).selectOption('ROBUST_SIX');
  await page.getByRole('button',{name:'Prepare robust six-exposure plan',exact:true}).click();
  for(const id of selectedIds)await page.getByLabel('Robust exposure for '+id,{exact:true}).setInputFiles({name:id+'.png',mimeType:'image/png',buffer:fixture.png});
  await page.getByText('Saved experiments',{exact:true}).click();await page.getByLabel('Fresnel username',{exact:true}).fill('operator');await page.getByLabel('Password',{exact:true}).fill('fixture');
  await page.getByRole('button',{name:'Sign in to saved experiments'}).click();await page.getByRole('button',{name:'Save and reconstruct robust surface',exact:true}).click();
  await page.getByRole('button',{name:'Cancel robust reconstruction',exact:true}).click();
  await expect(page.getByText('Reconstruction cancelled. Saved sources are available for retry.',{exact:true})).toBeVisible();
  expect(cancelled).toBe(true);await expect(page.getByText('6 / 6 selected exposures mapped',{exact:true})).toBeVisible();
  await expect(page.getByRole('heading',{name:'Robust surface reconstruction',exact:true})).toHaveCount(0);
  await expect(page.getByRole('region',{name:'Measurement workflow'})).toHaveAttribute('data-state','CANCELLED');
});
