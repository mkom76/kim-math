import type { PdfRegion } from '@/api/examPdf'
export type Clip = { source: string; bounds: PdfRegion; printedNumber: PdfRegion; continuations?: PdfRegion[]; reviewed: true }
export type Item = { questionId: number; source: string; regions: PdfRegion[] }
export type Form = { id: string; version: string; title: string; pages: number; questionPages: number; items: Item[] }
export type Area = { bounds: PdfRegion; printedNumber: PdfRegion; continuations?: PdfRegion[]; confident: boolean }
export type Side = 'question' | 'solution'

export function cacheKey(form: Form, item: Item, part: Side) {
  return ['notebook-area-v1', form.id, form.version, item.questionId, part].join(':')
}

export function validArea(area: Area, form: Form, part: Side) {
  const b=area?.bounds, m=area?.printedNumber
  const rest=area?.continuations ?? []
  return Array.isArray(rest) && rest.length<=5 && [b,m,...rest].every(r=>r && Number.isInteger(r.page) && r.page>0 && r.page<=form.pages &&
    (r.page<=form.questionPages)===(part==='question') && [r.x,r.y,r.width,r.height].every(Number.isFinite) &&
    r.x>=0 && r.y>=0 && r.width>0 && r.height>0 && r.x+r.width<=1 && r.y+r.height<=1) &&
    b.page===m.page && m.x>=b.x && m.y>=b.y && m.x+m.width<=b.x+b.width+1e-9 && m.y+m.height<=b.y+b.height+1e-9 &&
    m.width<=b.width*.25 && m.height<=.06 && m.x<=b.x+b.width*.25 && m.y<=b.y+b.height*.25
}

// Keep manually positioned boxes and masks. Expand only nearby vertical edges
// in the same column and append new pieces only after a matching prefix.
export function extendArea(saved: Area, detected: Area): Area | undefined {
  const old=[saved.bounds,...(saved.continuations ?? [])]
  const found=[detected.bounds,...(detected.continuations ?? [])]
  const result: PdfRegion[]=[]
  let changed=false
  for (const [i,b] of old.entries()) {
    const r=found[i]
    if (!r || b.page!==r.page || Math.abs(b.x-r.x)>.035 || Math.abs(b.width-r.width)>.07 ||
        Math.abs(b.y-r.y)>.035 || Math.abs(b.y+b.height-r.y-r.height)>.035) return
    const top=b.y-r.y>.001 && b.y-r.y<.018 ? r.y : b.y
    const bottom=b.y+b.height
    const end=r.y+r.height>.89 && r.y+r.height-bottom>.001 ? r.y+r.height : bottom
    if (top!==b.y || end!==bottom) {
      changed=true
      result.push({...b,y:top,height:end-top})
    } else result.push(b)
  }
  if (!changed && found.length===old.length) return
  return {...saved,bounds:result[0]!,continuations:[...result.slice(1),...found.slice(old.length)]}
}
