import { mount, flushPromises } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { extendArea } from './notebookAreas'
import Whole from './ExamAreaReview.vue'
import Clip from './NotebookPdfClip.vue'
import Review from './PdfNotebookReview.vue'

const api=vi.hoisted(()=>({get:vi.fn(),put:vi.fn(),post:vi.fn()}))
vi.mock('@/api/client',()=>({default:api}))
const area=(page:number,confident=true)=>({bounds:{page,x:.05,y:.1,width:.4,height:.3},
  printedNumber:{page,x:.06,y:.11,width:.03,height:.02},confident})
const form={id:'id',version:'v1',pages:3,questionPages:1,title:'S',
  items:[{source:'1',questionId:11,regions:[area(1).bounds]},{source:'2',questionId:12,regions:[area(1).bounds]}]}
const layout={question:{'1':area(1),'2':{...area(1),bounds:{...area(1).bounds,y:.5},printedNumber:{...area(1).printedNumber,y:.51}}},
  solution:{'1':area(2),'2':area(3,false)}}
const root='/tests/9/print-notebooks'
afterEach(()=>{
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  vi.resetAllMocks()
  localStorage.removeItem('notebook-area-v1:id:v1:12:solution')
})
function setup() {
  vi.stubGlobal('URL',{createObjectURL:()=> 'blob:page',revokeObjectURL:vi.fn()})
  vi.stubGlobal('Image',class { naturalWidth=900;naturalHeight=1300;decode=async()=>{} })
  vi.spyOn(HTMLCanvasElement.prototype,'getContext').mockReturnValue({drawImage:vi.fn(),fillRect:vi.fn()} as unknown as CanvasRenderingContext2D)
  vi.spyOn(HTMLCanvasElement.prototype,'toDataURL').mockReturnValue('data:image/jpeg;base64,aA==')
  api.get.mockImplementation(async (path:string)=>({data:path.endsWith('/areas')?{form,revision:null,layout}:new Blob()}))
  return mount(Whole,{props:{testId:9},global:{stubs:{'el-dialog':{template:'<div><slot/></div>'}}}})
}
describe('whole PDF review',()=>{
  it('only expands matching edges and keeps the confirmed mask and manual crops intact',()=>{
    const saved={...area(2),bounds:{...area(2).bounds,height:.81},
      continuations:[{...area(2).bounds,x:.52,y:.17,height:.25}]}
    const found={...saved,bounds:{...saved.bounds,y:.097,height:.82},
      continuations:[{...saved.continuations[0]!,y:.162,height:.258},area(3).bounds]}
    const updated=extendArea(saved,found)!
    expect(updated.bounds.y).toBeCloseTo(.097)
    expect(updated.bounds.height).toBeCloseTo(.82)
    expect(updated.printedNumber).toEqual(saved.printedNumber)
    expect(updated.continuations).toEqual(found.continuations)
    expect(saved.continuations[0]!.y).toBe(.17)
    expect(extendArea(updated,found)).toBeUndefined()
    expect(extendArea({...saved,bounds:area(2).bounds},found)).toBeUndefined()
    expect(extendArea({...saved,continuations:[area(3).bounds]},found)).toBeUndefined()
  })
  it('previews the entire exam without grades, groups pages, and saves every confirmed pair once',async()=>{
    const w=setup()
    await flushPromises()
    expect(w.findAll('article')).toHaveLength(2)
    expect(w.findAll('img')).toHaveLength(4)
    expect(api.get).toHaveBeenCalledTimes(4)
    expect(w.get('.primary').attributes('disabled')).toBeDefined()
    await w.get('header button').trigger('click')
    expect(w.findAll('article')).toHaveLength(1)
    await w.get('.row-title button').trigger('click')
    expect(w.get('.primary').attributes('disabled')).toBeUndefined()
    await w.get('.primary').trigger('click')
    await flushPromises()
    expect(api.put).toHaveBeenCalledWith(root+'/pdf/areas',expect.objectContaining({
      importId:'id',version:'v1',revision:null,pairs:[expect.objectContaining({source:'1'}),expect.objectContaining({source:'2'})]
    }))
    expect(w.emitted('saved')).toHaveLength(1)
    w.unmount()
  })
  it('applies an edited mask and keeps changes open on a concurrent save conflict',async()=>{
    const w=setup()
    await flushPromises()
    await w.findAll('.tile')[3]!.trigger('click')
    await flushPromises()
    const editor=w.getComponent(Clip)
    expect(editor.props('page')).toBe(3)
    const changed={...area(3).printedNumber,width:.025}
    editor.vm.$emit('confirm',{source:'2',bounds:area(3).bounds,printedNumber:changed,reviewed:true})
    await flushPromises()
    api.put.mockRejectedValueOnce({response:{status:409}})
    await w.get('.primary').trigger('click')
    await flushPromises()
    expect(api.put.mock.lastCall![1].pairs[1].solution.printedNumber).toEqual(changed)
    expect(w.get('[role=alert]').text()).toContain('다른 곳')
    expect(w.emitted('saved')).toBeUndefined()
    w.unmount()
  })
  it('uses a server-confirmed solution over local coordinates without opening the editor',async()=>{
    localStorage.setItem('notebook-area-v1:id:v1:12:solution',JSON.stringify(area(2)))
    const tail={...area(3).bounds,x:.55}
    const merged={...layout,solution:{...layout.solution,'2':{...area(3),continuations:[tail]}}}
    api.get.mockResolvedValue({data:{forms:[form],revision:'r1',confirmed:{id:'saved'},layouts:{id:merged},errors:{3:[12]}}})
    const w=mount(Review,{props:{testId:9,roster:[{studentId:3,studentName:'학생',submitted:true}]}})
    await flushPromises()
    expect(w.text()).toContain('서버에 확정된 영역')
    expect(w.findComponent(Clip).exists()).toBe(false)
    expect(api.get).toHaveBeenCalledTimes(1)
    await w.get('.submit').trigger('click')
    await flushPromises()
    const clips=api.post.mock.lastCall![1].pdf.clips
    expect(clips).toHaveLength(1)
    expect(clips[0].pair.solution.bounds.page).toBe(3)
    expect(clips[0].pair.solution.continuations).toEqual([tail])
    w.unmount()
  })
})
