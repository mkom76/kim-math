import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import NotebookPdfClip from './NotebookPdfClip.vue'

async function setup() {
  const wrapper = mount(NotebookPdfClip, { props: { image: 'data:,test', source: '15', page: 3, side: 'solution' } })
  const paper = wrapper.get('.paper')
  Object.assign(paper.element, {
    setPointerCapture: vi.fn(),
    getBoundingClientRect: () => ({ left: 0, top: 0, width: 500, height: 1000 }),
  })
  await wrapper.get('img').trigger('load')
  async function draw(x: number, y: number, u: number, v: number) {
    paper.element.dispatchEvent(new PointerEvent('pointerdown', { button: 0, pointerId: 1, clientX: x, clientY: y }))
    paper.element.dispatchEvent(new PointerEvent('pointerup', { pointerId: 1, clientX: u, clientY: v }))
    await wrapper.vm.$nextTick()
  }
  return { wrapper, draw, confirm: wrapper.get('.clip > button') }
}
describe('NotebookPdfClip', () => {
  it('pairs page-relative coordinates with the reviewed original number and clears stale reviews', async () => {
    const { wrapper, draw, confirm } = await setup()
    await draw(450, 300, 50, 100)
    await draw(60, 110, 90, 140)
    await confirm.trigger('click')
    expect(wrapper.emitted('confirm')?.[0]?.[0]).toMatchObject({
      source: '15', reviewed: true, bounds: { page: 3, x: .1, y: .1, width: .8 },
      printedNumber: { page: 3, x: .12, y: .11 },
    })
    await wrapper.setProps({ source: '7' })
    expect(wrapper.find('.mask').exists()).toBe(false)
    expect(confirm.attributes('disabled')).toBeDefined()
    expect(wrapper.emitted('invalidate')).toBeTruthy()
  })
  it('rejects outside or excessive masks and resets the mask on crop changes', async () => {
    const { wrapper, draw, confirm } = await setup()
    await draw(50, 100, 450, 300)
    for (const x of [10, 300]) {
      await draw(x, 110, 80, 140)
      expect(wrapper.find('[role=alert]').exists()).toBe(true)
      expect(confirm.attributes('disabled')).toBeDefined()
    }
    await draw(60, 110, 90, 140)
    await wrapper.get('.actions button').trigger('click')
    await draw(45, 90, 440, 280)
    expect(wrapper.find('.mask').exists()).toBe(false)
    expect(confirm.attributes('disabled')).toBeDefined()
  })
})
