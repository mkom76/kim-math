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
