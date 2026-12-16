import type {Manifest} from './data';

export type EvidenceKind='SYNTHETIC'|'OPTICAL_UNVALIDATED';
export interface RobustManifest extends Manifest {
  method:'ROBUST_SIX'; worstInverseInfinityNorm:string; subsets:number; robust:number; sdkVersion:string;
}
export interface RobustResult {
  method:'ROBUST_SIX'; sequenceId:string; sdkVersion:string; evidenceKind:EvidenceKind;
  width:number; height:number; sourceWidth:number; sourceHeight:number; sampleStep:number;
  sampleOriginX?:number; sampleOriginY?:number; roiWidth?:number; roiHeight?:number;
  lower:number[][]; upper:number[][]; normals:number[]; albedo:number[]; ambient:number[];
  uncertainty:number[]; outlierMask:number[]; suspectMask:number[]; status:string[];
  validPixels:number; processedPixels:number; work:number; elapsedMillis:number;
  termination:string; epsilon:number; sourceHashes:Record<string,string>; warnings?:string[];
  patternIds:string[];
  physicalAccuracyValidated?:boolean;
}

export function robustManifest(value:RobustManifest):RobustManifest {
  if(value.method!=='ROBUST_SIX' || !value.sequenceId || value.patterns?.length!==6 ||
    new Set(value.patterns.map(p=>p.id)).size!==6 || value.patterns.some(p=>!p.direction || p.role!=='DIRECTIONAL_LIGHT'))
    throw new Error('Fresnel did not return six distinct selected lights. No captures were accepted.');
  return value;
}

/** Validate identity and array shapes before displaying a restored result as belonging to a plan. */
export function robustResult(value:RobustResult,manifest:RobustManifest):RobustResult {
  const n=value.width*value.height;
  if(value.method!=='ROBUST_SIX' || value.sequenceId!==manifest.sequenceId ||
    !Number.isInteger(value.width) || !Number.isInteger(value.height) || value.width<1 || value.height<1 || n>4096 ||
    !Array.isArray(value.lower) || !Array.isArray(value.upper) || value.lower.length!==4 || value.upper.length!==4 ||
    [...value.lower,...value.upper].some(a=>!Array.isArray(a)||a.length!==n) || !Array.isArray(value.normals) || value.normals.length!==3*n ||
    [value.albedo,value.ambient,value.uncertainty,value.outlierMask,value.suspectMask,value.status].some(a=>!Array.isArray(a)||a.length!==n))
    throw new Error('The saved result does not match this six-exposure plan or its sampled image dimensions.');
  if([...value.lower,...value.upper,value.normals,value.albedo,value.ambient,value.uncertainty].some(a=>a.some(v=>!Number.isFinite(v))) ||
    [...value.outlierMask,...value.suspectMask].some(mask=>!Number.isInteger(mask)||mask<0||mask>63) ||
    value.status.some(status=>typeof status!=='string') ||
    value.lower.some((bounds,c)=>bounds.some((lo,p)=>lo>value.upper[c][p])) ||
    !Array.isArray(value.patternIds) || value.patternIds.length!==6 || value.patternIds.some((id,i)=>id!==manifest.patterns[i].id) ||
    !['SYNTHETIC','OPTICAL_UNVALIDATED'].includes(value.evidenceKind) || value.physicalAccuracyValidated===true ||
    value.validPixels!==value.status.filter(status=>status==='VALID').length ||
    !Number.isInteger(value.processedPixels)||value.processedPixels<0||value.processedPixels>n ||
    ![value.elapsedMillis,value.work,value.epsilon].every(v=>Number.isFinite(v)&&v>=0) ||
    ![value.sourceWidth,value.sourceHeight,value.sampleStep].every(v=>Number.isInteger(v)&&v>0))
    throw new Error('The reconstruction contains invalid bounds, status masks or provenance metadata.');
  return value;
}

/** A sequence ID binds the lights; these hashes independently bind the actual camera images. */
export async function verifiedRobustResult(value:RobustResult,manifest:RobustManifest,files:Record<string,File>) {
  robustResult(value,manifest);
  if(!value.sourceHashes || Object.keys(value.sourceHashes).length!==6)throw new Error('The reconstruction source hashes do not match these six camera images.');
  for(const pattern of manifest.patterns) {
    const file=files[pattern.id];
    if(!file)throw new Error('The reconstruction source hashes do not match these six camera images.');
    const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',await file.arrayBuffer())),b=>b.toString(16).padStart(2,'0')).join('');
    if(hash!==value.sourceHashes[pattern.id])throw new Error('The reconstruction source hashes do not match these six camera images.');
  }
  return value;
}

export async function robustRequest(auth:string,url:string,options:RequestInit={}) {
  const headers=new Headers(options.headers);headers.set('Authorization',auth);
  const response=await fetch(url,{...options,headers,cache:'no-store',credentials:'omit',redirect:'error'});
  if(!response.ok) {
    let detail=await response.text();
    try {const problem=JSON.parse(detail);detail=problem.detail??problem.message??problem.code??detail;} catch { /* plain text */ }
    throw new Error('Robust reconstruction failed (HTTP '+response.status+'). '+detail.slice(0,600));
  }
  return response;
}
