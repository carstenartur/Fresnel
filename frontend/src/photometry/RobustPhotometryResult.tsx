import {useEffect,useRef,useState} from 'react';
import {download} from './data';
import type {RobustManifest,RobustResult} from './robust';

const layers=['Relighting','Normals','Ambient','Model bound width','Definite outliers','Possible outliers','Validity'] as const;
type Layer=typeof layers[number];
const colors=[[226,78,78],[65,148,226],[246,183,58],[112,191,91],[172,115,221],[55,195,191]];
const statusColor:Record<string,number[]>={VALID:[60,172,91],MODEL_MISMATCH:[228,74,70],SATURATED:[252,193,65],
  NONFINITE:[200,80,165],NON_PHYSICAL:[171,103,206],AMBIGUOUS:[235,146,59],TIME_LIMIT:[125,132,147],
  CANCELLED:[125,132,147],NOT_PROCESSED:[92,98,110],NONFINITE_RESULT:[200,80,165],WORK_LIMIT:[125,132,147],TERM_LIMIT:[125,132,147]};
const statusNames:Record<string,string>={VALID:'Valid',MODEL_MISMATCH:'No model within the error bounds',SATURATED:'More than one clipped exposure',
  NONFINITE:'Invalid input intensity',NON_PHYSICAL:'Diffuse response is not physically supported',AMBIGUOUS:'Bounds do not support a unique normal',
  NONFINITE_RESULT:'Unrepresentable numerical result',TIME_LIMIT:'Time limit reached',CANCELLED:'Cancelled',NOT_PROCESSED:'Not processed',
  WORK_LIMIT:'Exact work limit reached',TERM_LIMIT:'Exact term limit reached'};
const pretty=(n:number)=>Number.isFinite(n)?Number(n.toPrecision(6)).toString():'—';
const bits=(mask:number,manifest:RobustManifest)=>manifest.patterns.filter((_,i)=>mask&(1<<i)).map(p=>p.id).join(', ')||'none';

export function RobustPhotometryResult({result,manifest}:{result:RobustResult;manifest:RobustManifest}) {
  const canvas=useRef<HTMLCanvasElement>(null);
  const [layer,setLayer]=useState<Layer>('Relighting'),[pixel,setPixel]=useState(0);
  const [light,setLight]=useState([0,0]);
  const n=result.width*result.height;
  const maximum=Math.max(0,...result.uncertainty.filter((v,i)=>result.status[i]==='VALID' && Number.isFinite(v)));
  const counts=result.status.reduce<Record<string,number>>((all,status)=>({...all,[status]:(all[status]??0)+1}),{});
  const p=Math.min(pixel,n-1),valid=result.status[p]==='VALID';
  const hasBounds=valid||result.status[p]==='AMBIGUOUS';
  useEffect(()=>{
    const ctx=canvas.current?.getContext('2d');if(!ctx)return;
    const image=ctx.createImageData(result.width,result.height);
    for(let i=0;i<n;i++) {
      let rgb:number[];
      const supported=result.status[i]==='VALID';
      if(layer==='Validity')rgb=statusColor[result.status[i]]??[92,98,110];
      else if(!supported)rgb=((i%result.width)+Math.floor(i/result.width))%2?[57,61,68]:[95,100,111];
      else if(layer==='Normals')rgb=result.normals.slice(3*i,3*i+3).map(v=>(v+1)*127.5);
      else if(layer==='Definite outliers'||layer==='Possible outliers') {
        const mask=(layer==='Definite outliers'?result.outlierMask:result.suspectMask)[i];
        rgb=mask?colors[Math.max(0,Math.floor(Math.log2(mask&-mask)))]:[25,37,48];
      } else if(layer==='Model bound width') {
        const t=maximum?result.uncertainty[i]/maximum:0;rgb=[255*t,190*(1-t),220*(1-t)];
      } else {
        const z=Math.sqrt(Math.max(0,1-light[0]**2-light[1]**2));
        const value=layer==='Ambient'?result.ambient[i]:result.albedo[i]*Math.max(0,
          light[0]*result.normals[3*i]+light[1]*result.normals[3*i+1]+z*result.normals[3*i+2]);
        const v=255*Math.max(0,Math.min(1,value))**(1/2.2);rgb=[v,v,v];
      }
      for(let j=0;j<3;j++)image.data[4*i+j]=rgb[j];image.data[4*i+3]=255;
    }
    ctx.putImageData(image,0,0);
  },[result,layer,light,maximum,n]);
  function move(x:number,y:number){const scale=Math.max(1,Math.hypot(x,y));setLight([x/scale,y/scale]);}
  return <section className="robust-result" aria-label="Robust reconstruction result">
    <h3>Robust surface reconstruction</h3>
    <p className="robust-evidence"><strong>{result.evidenceKind==='SYNTHETIC'?'Synthetic input · mathematical and software test':'Optical input · physical accuracy unvalidated'}</strong>.
      A successful solve does not establish optical accuracy.</p>
    <p role="status">{result.validPixels} of {n} sampled pixels are valid; {result.processedPixels} processed. Termination: {result.termination}.</p>
    <p>Source {result.sourceWidth} × {result.sourceHeight} pixels; sampled preview {result.width} × {result.height}, sampling step {result.sampleStep}.
      Unprocessed and invalid regions carry no reconstructed surface value. Fine structure between samples has not been measured by this reconstruction.</p>
    <p>Region in source pixels: left {result.sampleOriginX??0}, top {result.sampleOriginY??0}, width {result.roiWidth??result.sourceWidth}, height {result.roiHeight??result.sourceHeight}.
      Sample positions are reported in the original encoded pixel frame.</p>
    <label>Robust result layer <select aria-label="Robust result layer" value={layer} onChange={e=>setLayer(e.target.value as Layer)}>{layers.map(x=><option key={x}>{x}</option>)}</select></label>
    <canvas ref={canvas} width={result.width} height={result.height} aria-label="Robust sampled surface map"
      onClick={e=>{const box=e.currentTarget.getBoundingClientRect();setPixel(Math.min(result.height-1,Math.floor((e.clientY-box.top)/box.height*result.height))*result.width+
        Math.min(result.width-1,Math.floor((e.clientX-box.left)/box.width*result.width)));}}/>
    {layer==='Relighting' && <div>
      <label>Robust light horizontal <input type="range" min="-1" max="1" step=".01" value={light[0]} onChange={e=>move(+e.target.value,light[1])}/></label>
      <label>Robust light vertical <input type="range" min="-1" max="1" step=".01" value={light[1]} onChange={e=>move(light[0],+e.target.value)}/></label>
    </div>}
    {layer==='Model bound width' && <p>Blue: 0; red: {pretty(maximum)} maximum coordinate half-width. These are bounds under the supplied error model, not statistical confidence intervals.</p>}
    {(layer==='Definite outliers'||layer==='Possible outliers') && <>
      <p>{layer==='Definite outliers'?'Definite outliers follow from the model enclosures.':'Possible outliers are midpoint residual hints; they are not proven bad exposures.'} Colors identify the first flagged exposure; the pixel details list all flags.</p>
      <ul className="robust-legend">{manifest.patterns.map((pattern,i)=><li key={pattern.id}><span style={{background:'rgb('+colors[i].join(',')+')'}}/>{pattern.id} · {result[layer==='Definite outliers'?'outlierMask':'suspectMask'].filter(mask=>mask&(1<<i)).length} samples</li>)}</ul>
    </>}
    <ul className="robust-legend" aria-label="Validity legend">{Object.entries(counts).map(([status,count])=><li key={status}>
      <span style={{background:'rgb('+(statusColor[status]??[92,98,110]).join(',')+')'}}/>{statusNames[status]??status} ({status}): {count}</li>)}</ul>
    <p>Grey checkerboard marks unsupported samples in surface layers. Use Validity to distinguish model mismatch, saturation, ambiguous solutions and samples not processed before the limit.</p>
    <details open><summary>Inspect a sampled pixel and its bounds</summary>
      <label>Sample column <input type="number" min="0" max={result.width-1} value={p%result.width}
        onChange={e=>setPixel(Math.floor(p/result.width)*result.width+Math.max(0,Math.min(result.width-1,+e.target.value)))}/></label>
      <label>Sample row <input type="number" min="0" max={result.height-1} value={Math.floor(p/result.width)}
        onChange={e=>setPixel(Math.max(0,Math.min(result.height-1,+e.target.value))*result.width+p%result.width)}/></label>
      <p>Sample status: <strong>{result.status[p]}</strong>. Definite outliers: {bits(result.outlierMask[p],manifest)}. Possible outliers: {bits(result.suspectMask[p],manifest)}.</p>
      <p>Source pixel: {(result.sampleOriginX??0)+(p%result.width)*result.sampleStep}, {(result.sampleOriginY??0)+Math.floor(p/result.width)*result.sampleStep}.</p>
      {hasBounds?<table><caption>Coordinate bounds for ε = {pretty(result.epsilon)} in linear intensity</caption><thead><tr><th>Coefficient</th><th>Lower bound</th><th>Upper bound</th></tr></thead>
        <tbody>{['Ambient','Diffuse x','Diffuse y','Diffuse z'].map((name,j)=><tr key={name}><th scope="row">{name}</th><td>{pretty(result.lower[j][p])}</td><td>{pretty(result.upper[j][p])}</td></tr>)}</tbody></table>:
        <p>No accepted coefficient or normal is displayed for this sample.</p>}
      {!valid&&hasBounds&&<p>The coefficient enclosure is ambiguous. A unique surface normal is not supported.</p>}
      <p>Bounds assume the light calibration, an absolute inlier error of at most ε, and at most one arbitrary bad reading among six. They exclude unmodelled motion, shadows, radiometric calibration errors and specular response. The displayed center of coordinate bounds need not itself be a feasible model.</p>
    </details>
    <h4>Method comparison</h4>
    <table><thead><tr><th>Criterion</th><th>Robust six exposures</th><th>Existing photometric reconstruction</th></tr></thead><tbody>
      <tr><th scope="row">Acquisitions</th><td>6 selected directional exposures; ambient estimated</td><td>{manifest.geometry.lightCount} directional + dark + flat = {manifest.geometry.lightCount+2} (default 10)</td></tr>
      <tr><th scope="row">Computation in this run</th><td>{pretty(result.elapsedMillis)} ms; {result.work.toLocaleString()} exact work units; {result.processedPixels} samples</td><td>Not run on this experiment. Run and save the conventional method separately.</td></tr>
      <tr><th scope="row">Accuracy evidence</th><td>{result.evidenceKind==='SYNTHETIC'?'Synthetic model only':'No physical reference measurement provided'}</td><td>A comparison requires the same stable scene and an independent normal/height reference.</td></tr>
      <tr><th scope="row">Uncertainty</th><td>Coordinate bounds under the stated error model</td><td>Residual and quality score; no exact adversarial-error bound</td></tr>
    </tbody></table>
    <p>Acquisition counts alone do not measure quality: the existing four-light configuration also uses six images including dark and flat. Disagreement between methods is not a measurement of absolute accuracy.</p>
    {result.warnings?.length? <ul>{result.warnings.map(w=><li key={w}>{w}</li>)}</ul>:null}
    <button type="button" onClick={()=>download(new Blob([JSON.stringify({manifest,...result},null,2)],{type:'application/json'}),'robust-photometry-result.json')}>Download robust result and provenance</button>
  </section>;
}
