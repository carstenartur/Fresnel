import {AdaptiveExposurePanel} from './AdaptiveExposurePanel';
import {useEffect,useMemo,useRef,useState} from 'react';
import {MeasurementArchive} from '../measurement/MeasurementArchive';
import {MeasurementWorkflow,useMeasurementTrack,type WorkflowSource} from '../measurement/MeasurementWorkflow';
import {generator,pluginId,type Geometry} from './data';
import {PhotometryCamera} from './PhotometryCamera';
import {PatternPresenter} from './PatternPresenter';
import {RobustPhotometryResult} from './RobustPhotometryResult';
import {robustManifest,robustRequest,verifiedRobustResult,type EvidenceKind,type RobustManifest,type RobustResult} from './robust';
import './photometry.css';
import {fullRegion,regionFrom,type Region} from './setup';

const sources:WorkflowSource[]=[
  {key:'photometry/robust',label:'Six mapped exposures',captureId:'photometry-robust-manual',analysisId:'photometry-robust-archive',archiveId:'photometry-robust-archive',planned:6,requiresTarget:true},
  {key:'photometry/camera',label:'Synchronized Photographer',captureId:'photometry-camera',analysisId:'photometry-robust-archive',archiveId:'photometry-robust-archive',planned:6,requiresTarget:true,requiresSession:true},
];

function useExposureUrl(file:File|undefined) {
  const [url,setUrl]=useState('');
  useEffect(()=>{if(!file){setUrl('');return;}const next=URL.createObjectURL(file);setUrl(next);return()=>URL.revokeObjectURL(next);},[file]);
  return url;
}
function ExposureThumbnail({file,id}:{file:File;id:string}) {
  const url=useExposureUrl(file);
  return url?<img className="robust-exposure-thumbnail" src={url} alt={id+' exposure preview'} loading="lazy" decoding="async"/>:null;
}
function RegionPreview({file,roi}:{file:File;roi:Region}) {
  const url=useExposureUrl(file);
  return <details><summary>Object region preview</summary><p>The outlined region is sampled before the exact reconstruction. Percentages refer to the unchanged image frame.</p>
    {url&&<div className="robust-region-preview"><img src={url} alt="Robust object region in the first mapped exposure"/>
      <div style={{left:roi.left*100+'%',top:roi.top*100+'%',width:Math.max(0,roi.right-roi.left)*100+'%',height:Math.max(0,roi.bottom-roi.top)*100+'%'}}/>
    </div>}</details>;
}

export function RobustPhotometryPanel({geometry,validGeometry,onBusyChange,onGeometryRestore}:{geometry:Geometry;validGeometry:boolean;onBusyChange:(busy:boolean)=>void;onGeometryRestore:(geometry:Geometry)=>void}) {
  const [manifest,setManifest]=useState<RobustManifest|null>(null),[files,setFiles]=useState<Record<string,File>>({});
  const [selected,select]=useState(''),[sourceSessionId,setSourceSessionId]=useState<string>();
  const [result,setResult]=useState<RobustResult|null>(null),[error,setError]=useState('');
  const [busy,setBusy]=useState(false),[running,setRunning]=useState(false),[cancelled,setCancelled]=useState(false);
  const [archiveBusy,setArchiveBusy]=useState(false);
  const [epsilon,setEpsilon]=useState(.005),[maxPixels,setMaxPixels]=useState(1024),[maxDurationSeconds,setMaxDurationSeconds]=useState(60);
  const [evidenceKind,setEvidenceKind]=useState<EvidenceKind>('OPTICAL_UNVALIDATED');
  const [roi,setRoi]=useState<Region>(fullRegion);
  const generation=useRef(0),latestPlan=useRef<RobustManifest|null>(null);
  const latestFiles=useRef<Record<string,File>>({});
  const mounted=useRef(true);
  const operation=useRef<{auth:string;url:string;cancelRequested:boolean}|null>(null);
  const filesReady=!!manifest && manifest.patterns.every(p=>files[p.id]);
  const settingsReady=Number.isFinite(epsilon)&&epsilon>=0&&epsilon<=.1&&Number.isInteger(maxPixels)&&maxPixels>=1&&maxPixels<=4096&&
    Number.isInteger(maxDurationSeconds)&&maxDurationSeconds>=1&&maxDurationSeconds<=120&&
    Object.values(roi).every(v=>Number.isFinite(v)&&v>=0&&v<=1)&&roi.left<roi.right&&roi.top<roi.bottom;
  const activate=useMeasurementTrack('photometry/robust',useMemo(()=>({
    artifacts:Object.entries(files).map(([role,file])=>({role,file,sha256:result?.sourceHashes[role]})),planned:6,
    ready:filesReady,calibrating:busy,analyzing:running,completed:!!result,cancelled,error,session:sourceSessionId,
  }),[files,result,filesReady,busy,running,cancelled,error,sourceSessionId]));
  useEffect(()=>{onBusyChange(busy||running||archiveBusy);return()=>onBusyChange(false);},[busy,running,archiveBusy,onBusyChange]);
  useEffect(()=>{mounted.current=true;return()=>{
    mounted.current=false;
    generation.current++;
    const active=operation.current;
    if(active)void robustRequest(active.auth,active.url,{method:'DELETE',keepalive:true}).catch(()=>undefined);
  };},[]);
  async function prepare(settings:Geometry=geometry,restored?:Record<string,File>,sourceId?:string,kind?:EvidenceKind) {
    const ticket=++generation.current;
    setBusy(true);setError('');setCancelled(false);setResult(null);
    try {
      const plan=robustManifest(await (await generator('robust-plan',settings)).json());
      if(ticket!==generation.current)return;
      if(restored && Object.keys(restored).some(id=>!plan.patterns.some(p=>p.id===id)))
        throw new Error('Saved images do not match the selected six light IDs.');
      latestPlan.current=plan;latestFiles.current=restored??{};setManifest(plan);setFiles(latestFiles.current);select(plan.patterns[0].id);setSourceSessionId(sourceId);
      if(restored)onGeometryRestore(plan.geometry);
      if(kind)setEvidenceKind(kind);if(restored)activate();
    }catch(e){if(ticket===generation.current)setError(e instanceof Error?e.message:String(e));throw e;}
    finally{if(ticket===generation.current)setBusy(false);}
  }
  async function reconstruct(id:string,auth:string,previousAttempt?:string,parameters?:Record<string,unknown>):Promise<'completed'|'cancelled'|void> {
    if(!mounted.current)return;
    const plan=latestPlan.current;if(!plan||!settingsReady)throw new Error('Prepare a valid plan and reconstruction settings first.');
    const savedSettings=parameters?.reconstruction as {epsilon:number;maxPixels:number;maxDurationSeconds:number}|undefined;
    const settings=savedSettings??{epsilon,maxPixels,maxDurationSeconds};
    const ticket=++generation.current,attemptId=crypto.randomUUID();
    operation.current={auth,url:'/api/measurement-sessions/'+id+'/analysis/'+attemptId,cancelRequested:false};
    setRunning(true);setCancelled(false);setResult(null);setError('');activate();
    try {
      const response=await robustRequest(auth,'/api/measurement-sessions/'+id+'/robust-reconstruction',{
        method:'POST',headers:{'Content-Type':'application/json'},
        body:JSON.stringify({attemptId,previousAttemptId:previousAttempt,...settings})});
      const solved=await verifiedRobustResult(await response.json(),plan,latestFiles.current);
      if(ticket!==generation.current)return;
      setResult(solved);setCancelled(solved.termination==='CANCELLED');setSourceSessionId(id);
      return 'completed';
    }catch(e){
      if(operation.current?.cancelRequested){if(ticket===generation.current){setError('');setCancelled(true);}return 'cancelled';}
      if(ticket===generation.current)setError(e instanceof Error?e.message:String(e));throw e;
    }
    finally{if(ticket===generation.current){operation.current=null;setRunning(false);}}
  }
  async function cancel(){const active=operation.current;if(!active)return;active.cancelRequested=true;
    try {await robustRequest(active.auth,active.url,{method:'DELETE'});setCancelled(true);}catch(e){active.cancelRequested=false;throw e;}}
  const currentPattern=manifest?.patterns.find(p=>p.id===selected);
  return <section aria-label="Robust six-exposure workflow">
    <h3>Robust six-exposure method</h3>
    <p>Prepare six selected lights, acquire or map one image for each light, then save and reconstruct in the existing experiment archive.
      Dark and flat images are not required for this method; ambient illumination is estimated with the three diffuse response coefficients.</p>
    <p>Exact reconstruction uses a bounded sampled preview. Large originals are preserved, while the selected pixel and time limits keep the exact SDK calculation bounded.</p>
    <MeasurementWorkflow sources={sources} target={manifest?.sequenceId} targetId="parameters-display-photometric-stereo" targetError={!manifest&&error||undefined}/>
    <button type="button" disabled={!validGeometry||busy||running||archiveBusy||!!manifest} onClick={()=>void prepare().catch(()=>undefined)}>Prepare robust six-exposure plan</button>
    {manifest && <>
      <p>Selected {manifest.patterns.length} of 8 candidate lights: <strong>{manifest.patterns.map(p=>p.id).join(', ')}</strong>.</p>
      <details><summary>Calibration and exact planning evidence</summary>
        <p>SDK {manifest.sdkVersion}. Exact worst inverse infinity norm: <code>{manifest.worstInverseInfinityNorm}</code>.
          This is an error amplification bound for calibrated light coefficients, not an optical accuracy claim.</p>
        <p>Sequence <code>{manifest.sequenceId}</code>. {manifest.subsets} planning subsets; {manifest.robust} robust subsets.</p>
      </details>
      <label>Input provenance <select aria-label="Input provenance" disabled={busy||running||archiveBusy||Object.keys(files).length>0} value={evidenceKind} onChange={e=>{setEvidenceKind(e.target.value as EvidenceKind);setResult(null);}}>
        <option value="OPTICAL_UNVALIDATED">Camera images · optical accuracy unvalidated</option>
        <option value="SYNTHETIC">Synthetic simulation or mock camera</option>
      </select></label>
      <p>Use “Synthetic” for software fixtures and mock cameras. This label records the declared source; it does not certify physical validation.</p>
      <PhotometryCamera key={manifest.sequenceId} manifest={manifest} evidenceKind={evidenceKind}
        onRestore={(g,images,sourceId,kind)=>prepare(g,images,sourceId,kind)}/>
      <section id="photometry-robust-manual" tabIndex={-1} onFocusCapture={activate}>
        <h4>Map existing exposures to the selected lights</h4>
        <p>Assign by the illumination ID used during capture. Filename order is never used. Supply opaque upright sRGB RGB8 PNG or JPEG files, at most 20 MiB each.
          Convert grayscale, 16-bit and rotated originals consistently before import. All six images must have identical dimensions and unchanged exposure, focus, white balance and framing.</p>
        <table className="robust-mapping"><thead><tr><th>Selected light</th><th>Camera file</th></tr></thead><tbody>
          {manifest.patterns.map(p=><tr key={p.id}><th scope="row">{p.id}</th><td>
            <label>Robust exposure for {p.id}<input type="file" accept="image/png,image/jpeg" disabled={busy||running||archiveBusy}
              onChange={e=>{const file=e.target.files?.[0];if(!file)return;
                if(file.size>20*1024*1024){setError('Each exposure must be at most 20 MiB.');e.target.value='';return;}
                if(!['image/png','image/jpeg'].includes(file.type)){setError('Choose an opaque PNG or JPEG camera image.');e.target.value='';return;}
                latestFiles.current={...latestFiles.current,[p.id]:file};setFiles(latestFiles.current);setSourceSessionId(undefined);setResult(null);setError('');setCancelled(false);activate();}}/>
            </label>{files[p.id]&&<><span>{files[p.id].name}</span><ExposureThumbnail file={files[p.id]} id={p.id}/></>}
          </td></tr>)}
        </tbody></table>
        <p role="status">{Object.keys(files).length} / 6 selected exposures mapped</p>
        <button type="button" disabled={busy||running||archiveBusy||!Object.keys(files).length} onClick={()=>{latestFiles.current={};setFiles({});setSourceSessionId(undefined);setResult(null);setError('');}}>Clear mapped exposures</button>
        <label>Selected robust pattern <select aria-label="Selected robust pattern" disabled={busy||running||archiveBusy} value={selected} onChange={e=>select(e.target.value)}>
          {manifest.patterns.map(p=><option key={p.id}>{p.id}</option>)}</select></label>
        {currentPattern&&<PatternPresenter key={manifest.sequenceId+selected} manifest={manifest} pattern={currentPattern}/>}
      </section>
      <fieldset disabled={busy||running||archiveBusy}><legend>Exact reconstruction limits</legend>
        {(['left','top','right','bottom'] as const).map(edge=><label key={edge}>Robust region {edge} (%) <input type="number" min="0" max="100" step="1" value={roi[edge]*100}
          onChange={e=>{setRoi(current=>({...current,[edge]:+e.target.value/100}));setResult(null);}}/></label>)}
        <label>Inlier intensity error bound ε <input type="number" min="0" max=".1" step=".001" value={epsilon} onChange={e=>{setEpsilon(+e.target.value);setResult(null);}}/></label>
        <label>Maximum sampled pixels <select aria-label="Maximum sampled pixels" value={maxPixels} onChange={e=>{setMaxPixels(+e.target.value);setResult(null);}}>
          {[256,1024,4096].map(v=><option key={v} value={v}>{v}</option>)}</select></label>
        <label>Maximum reconstruction seconds <input type="number" min="1" max="120" step="1" value={maxDurationSeconds} onChange={e=>{setMaxDurationSeconds(+e.target.value);setResult(null);}}/></label>
      </fieldset>
      {files[manifest.patterns[0].id]&&<RegionPreview file={files[manifest.patterns[0].id]} roi={roi}/>}
      <p>ε is an absolute bound on each inlier in linear intensity [0,1]. The initial value is a trial setting and must be calibrated for the camera/display setup. One arbitrary bad reading per pixel is permitted by the mathematical model.</p>
      {!settingsReady&&<p role="alert">Select a nonempty region within 0–100%, ε from 0 to 0.1, at most 4096 sampled pixels and a time limit from 1 to 120 seconds.</p>}
      <p>Sign in to Saved experiments, then choose “Save and reconstruct robust surface”. Original image bytes, their explicit IDs, checksums and the reconstruction result are kept together.</p>
    </>}
    <MeasurementArchive anchorId="photometry-robust-archive" pluginId={pluginId}
      onBusyChange={setArchiveBusy}
      parameters={{method:'ROBUST_SIX',geometry:manifest?.geometry??geometry,evidenceKind,roi,reconstruction:{epsilon,maxPixels,maxDurationSeconds}}} steps={manifest?.patterns.map(p=>p.id)??[]} files={files}
      sourceSessionId={sourceSessionId} acceptsSteps={steps=>steps.length===6&&steps.every(id=>/^(inner|outer)-[1-4]$/.test(id))}
      serverAnalysis={{ready:filesReady&&settingsReady,running,start:reconstruct,stop:cancel}}
      onRestore={async(parameters,images,sourceId)=>{
        if(parameters.method!=='ROBUST_SIX')throw new Error('This saved experiment belongs to the conventional reconstruction method.');
        const kind=parameters.evidenceKind==='SYNTHETIC'?'SYNTHETIC':'OPTICAL_UNVALIDATED';
        setRoi(regionFrom(parameters.roi));
        const settings=parameters.reconstruction as {epsilon?:number;maxPixels?:number;maxDurationSeconds?:number}|undefined;
        setEpsilon(settings?.epsilon??.005);setMaxPixels(settings?.maxPixels??1024);setMaxDurationSeconds(settings?.maxDurationSeconds??60);
        await prepare(parameters.geometry as Geometry,images,sourceId,kind);
      }}
      onResult={async blob=>{const plan=latestPlan.current,images=latestFiles.current,ticket=generation.current;if(plan){
        const solved=await verifiedRobustResult(JSON.parse(await blob.text()),plan,images);
        if(mounted.current&&ticket===generation.current&&images===latestFiles.current)setResult(solved);
      }}}/>
    {running&&<p role="status">Exact reconstruction is running on the saved samples. The result will report its processed count and any time limit.</p>}
    {manifest&&<AdaptiveExposurePanel plan={manifest} key={manifest.sequenceId}/>}
    {result&&manifest&&<RobustPhotometryResult result={result} manifest={manifest}/>}
    {error&&<p role="alert">{error}</p>}
  </section>;
}
