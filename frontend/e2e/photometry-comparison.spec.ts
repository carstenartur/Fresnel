import {expect,test} from '@playwright/test';
import {readFileSync,mkdtempSync,rmSync,writeFileSync,mkdirSync,existsSync} from 'node:fs';
import {execFileSync} from 'node:child_process';
import {tmpdir} from 'node:os';
import {join,resolve} from 'node:path';
import {reconstruct,type Light} from '../src/photometry/solve';

type Case={name:string;width:number;height:number;truth:number[][];frames:number[][];errorTolerance:number};
type Fixture={provenance:string;selectedLights:Array<{id:string;x:number;y:number;z:number}>;comparisonCases:Case[]};
const fixture=JSON.parse(readFileSync(resolve('e2e/fixtures/robust-synthetic-comparison.json'),'utf8')) as Fixture;
const lights:Light[]=fixture.selectedLights.map(light=>({...light,relativeIntensity:1}));

/** A changed dark subtraction, light order or sparse-outlier branch must break known-truth recovery. */
test('existing solver retains known surface normals on the same six-light control data',()=>{
  for(const item of fixture.comparisonCases.filter(c=>c.name==='clean_exact'||c.name==='single_outlier_exact')) {
    const n=item.width*item.height;
    const grid=reconstruct(lights,Float32Array.from(item.truth[0]),new Float32Array(n).fill(.8),item.frames.map(a=>Float32Array.from(a)));
    expect(Array.from(grid.valid),item.name).toEqual(new Array(n).fill(1));
    for(let p=0;p<n;p++) {
      const length=Math.hypot(item.truth[1][p],item.truth[2][p],item.truth[3][p]);
      expect(grid.albedo[p],item.name).toBeCloseTo(length,5);
      for(let c=0;c<3;c++)expect(grid.normals[3*p+c],item.name).toBeCloseTo(item.truth[c+1][p]/length,5);
    }
  }
});

test('measure the actual existing solver in Chromium against the SDK synthetic cases',async({page,browser})=>{
  test.skip(process.env.FRESNEL_PHOTOMETRY_BENCHMARK!=='1','Opt-in timing experiment; ordinary numerical and UI regressions remain enabled.');
  test.setTimeout(120_000);
  const generated=resolve('../measurement-core/target/robust-photometry-benchmark.json');
  expect(existsSync(generated),'Run the Maven photometry benchmark first').toBe(true);
  const sdk=JSON.parse(readFileSync(generated,'utf8')) as Fixture & Record<string,unknown>;
  const temporary=mkdtempSync(join(tmpdir(),'fresnel-photometry-comparison-'));
  let code:string;
  try {
    // Compile the production source. There is no copied least-squares implementation in this test.
    execFileSync(process.execPath,[resolve('node_modules/typescript/bin/tsc'),resolve('src/photometry/solve.ts'),
      '--ignoreConfig','--target','ES2022','--module','ESNext','--skipLibCheck','--outDir',temporary],{stdio:'pipe'});
    code=readFileSync(join(temporary,'solve.js'),'utf8');
  }finally{rmSync(temporary,{recursive:true,force:true});}
  const result=await page.evaluate(async({source,input})=>{
    const url=URL.createObjectURL(new Blob([source],{type:'text/javascript'}));
    const solver=await import(url);URL.revokeObjectURL(url);
    const rows=input.selectedLights.map(light=>({...light,relativeIntensity:1}));
    const cases=input.comparisonCases.map(item=>{
      const n=item.width*item.height,dark=Float32Array.from(item.truth[0]);
      const flat=new Float32Array(n).fill(.8),frames=item.frames.map(a=>Float32Array.from(a));
      const grid=solver.reconstruct(rows,dark,flat,frames);
      const errors:number[]=[],albedoErrors:number[]=[];
      for(let p=0;p<n;p++)if(grid.valid[p]){
        const magnitude=Math.hypot(item.truth[1][p],item.truth[2][p],item.truth[3][p]);
        const measured=Math.hypot(...Array.from(grid.normals.slice(3*p,3*p+3)) as number[]);
        let dot=0;for(let c=0;c<3;c++)dot+=item.truth[c+1][p]/magnitude*grid.normals[3*p+c]/measured;
        errors.push(Math.acos(Math.max(-1,Math.min(1,dot)))*180/Math.PI);
        albedoErrors.push(Math.abs(grid.albedo[p]-magnitude));
      }
      errors.sort((a,b)=>a-b);
      // Timing uses the same prepared arrays. The average is measured over many real solves.
      for(let i=0;i<20;i++)solver.reconstruct(rows,dark,flat,frames);
      let checksum=0;const start=performance.now(),repeats=1000;
      for(let i=0;i<repeats;i++)checksum+=solver.reconstruct(rows,dark,flat,frames).normals[0];
      return {name:item.name,pixels:n,validPixels:errors.length,
        maximumNormalAngleDegrees:errors.length?errors[errors.length-1]:null,
        medianNormalAngleDegrees:errors.length?errors[Math.floor(errors.length/2)]:null,
        maximumAlbedoError:albedoErrors.length?Math.max(...albedoErrors):null,
        elapsedMillisPerSolve:(performance.now()-start)/repeats,repeats,checksum};
    });
    const scaling=[];
    for(const side of [16,32,64,512]){
      const n=side*side,dark=new Float32Array(n),flat=new Float32Array(n).fill(.8);
      const frames=Array.from({length:6},()=>new Float32Array(n));
      for(let p=0;p<n;p++){
        // The small grids use the SDK benchmark's surface field. The large grid scales its
        // slope variation so all readings remain in range, with a distinct model at each pixel.
        const t=n<=4096?p:p*4096/n;
        const truth=[.08+t*1e-6,.12+t*1e-5,-.06+t*1e-6,.45+t*1e-5];dark[p]=truth[0];
        for(let i=0;i<6;i++)frames[i][p]=truth[0]+rows[i].x*truth[1]+rows[i].y*truth[2]+rows[i].z*truth[3]+(i===p%6?.27:0);
      }
      for(let i=0;i<3;i++)solver.reconstruct(rows,dark,flat,frames);
      const repeats=Math.max(3,Math.min(1000,Math.ceil(300000/n))),timings=[];
      let checksum=0,validPixels=0;
      for(let trial=0;trial<5;trial++){
        const start=performance.now();
        for(let repeat=0;repeat<repeats;repeat++){
          const grid=solver.reconstruct(rows,dark,flat,frames);checksum+=grid.normals[0];
          if(trial===0&&repeat===0)validPixels=Array.from(grid.valid as Uint8Array).filter(Boolean).length;
        }
        timings.push((performance.now()-start)/repeats);
      }
      timings.sort((a,b)=>a-b);
      scaling.push({side,pixels:n,validPixels,medianMillis:timings[2],minimumMillis:timings[0],maximumMillis:timings[4],repeats,checksum});
    }
    return {cases,scaling};
  },{source:code,input:sdk});
  for(const row of result.cases.filter(c=>c.name==='clean_exact'||c.name==='single_outlier_exact')){
    expect(row.validPixels).toBe(row.pixels);expect(row.maximumNormalAngleDegrees).toBeLessThan(.001);
  }
  for(const row of result.scaling)expect(row.validPixels).toBe(row.pixels);
  const report={provenance:'SYNTHETIC_LINEAR_MODEL_NO_OPTICAL_MEASUREMENTS',
    baselineImplementation:'Unmodified frontend/src/photometry/solve.ts compiled and executed in Chromium',
    browser:browser.version(),node:process.version,
    acquisitionCounts:{robust:6,sameLightControl:8,ordinaryDefault:10,ordinaryFourLight:6},
    caveats:['The same-light control has an ideal dark and flat exposure in addition to the six selected lights.',
      'It isolates solver behaviour; the default conventional capture uses a different eight-light layout.',
      'SDK measurements run in the JVM; conventional measurements run in Chromium. Decode/transfer excluded.',
      'No noisy dark reference, physical radiometry, alignment error or optical ground truth is included.',
      'The default 512-side conventional limit is measured; extrapolated megapixel SDK times are not measurements.'],
    sdk,baseline:result};
  mkdirSync(resolve('test-results'),{recursive:true});
  writeFileSync(resolve('test-results/photometry-comparison.json'),JSON.stringify(report,null,2)+'\n');
});
