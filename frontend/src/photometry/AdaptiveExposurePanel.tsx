import {useState} from 'react';
import {download,generator,type Manifest} from './data';

interface Decision { reason: string; nextId?: string; uncertainty: number; predicted: number }

export function AdaptiveExposurePanel({plan}:{plan:Manifest}) {
  const [ids,setIds]=useState(plan.patterns.map(p=>p.id));
  const [decision,setDecision]=useState<Decision>();
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  async function run(task:()=>Promise<void>){
    setBusy(true);setError('');
    try {await task();} catch {setError('Check the measurements and retry.');}
    finally {setBusy(false);}
  }
  return <details>
    <summary>Plan extra exposures from measured noise</summary>
    <p>Enter the standard deviation of repeated linear intensity readings per light. Use the same units for expected noise.
      The target is the root sum of directional coefficient variances. Extra patterns are separate from the six-frame archive.</p>
    <form onChange={()=>setDecision(undefined)} onSubmit={event=>{
      event.preventDefault();
      const values=new FormData(event.currentTarget);
      const measured=Object.fromEntries(ids.map(id=>[id,Number(values.get(id))]));
      void run(async()=>{
        const response=await fetch('/api/measurements/display-photometric-stereo/adaptive-exposure',{
          method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({geometry:plan.geometry,measured,
            target:Number(values.get('target')),budget:Number(values.get('budget')),expectedNoise:Number(values.get('noise'))})});
        if(!response.ok)throw new Error();
        setDecision(await response.json());
      });
    }}>
      <fieldset disabled={busy}>
        {ids.map(id=><label key={id}>{id} σ <input type="number" step="any" min="0.000000001" required name={id}/></label>)}
        <label>Expected noise <input type="number" step="any" min="0.000000001" required name="noise"/></label>
        <label>Target uncertainty <input type="number" step="any" min="0" required name="target"/></label>
        <label>Total budget <input type="number" min={ids.length} max="8" defaultValue="8" name="budget" required/></label>
        <button type="submit">Evaluate exposure plan</button>
      </fieldset>
    </form>
    {decision&&<p role="status">{decision.reason} {decision.nextId} · uncertainty {decision.uncertainty} → {decision.predicted}</p>}
    {decision?.nextId&&<button type="button" disabled={busy} onClick={()=>void run(async()=>{
      const id=decision.nextId!;
      download(await (await generator('robust-patterns/'+id,plan.geometry)).blob(),id+'.png');
      setIds([...ids,id]);setDecision(undefined);
    })}>Download next light and add measurement</button>}
    {error&&<p role="alert">{error}</p>}
  </details>;
}
