import { describe, expect, it, vi } from 'vitest'
import { parseHandwriting, planHandwriting, composeNotebookSolution } from './handwritingComposer'
import type { NotebookSolution } from '@/api/solutionNotebook'

const measure = (text: string, em: number) => Array.from(text).length * em * 0.7
const solution: NotebookSolution = {
  title: '대입해서 계산하기',
  steps: ['a=2, b=3이므로', 'a+b=2+3=5이다.'],
  answer: '5',
  diagram: '',
}
describe('Q&A 실제 필체 조합과 손글씨 보완 글꼴', () => {
  it('제목·모든 단계·그림 설명·정답을 순서대로 빠짐없이 배치한다', () => {
    const s = { ...solution, diagram: '그림 설명도 보존' }
    const plan = planHandwriting(s, measure)
    const text = plan.marks.map((m) => m.text).join('')
    expect(text).toBe(
      [s.title, ...s.steps, s.diagram, `답: ${s.answer}`].join('').replace(/\s/g, ''),
    )
    expect(plan.usedFallbackFont).toBe(true)
    expect(plan.marks.some((m) => m.text === '이므로' && !m.native)).toBe(true)
    expect(plan.marks.some((m) => m.text === '대' && m.native)).toBe(true)
    expect(
      plan.marks
        .filter((m) => m.answer)
        .map((m) => m.text)
        .join(''),
    ).toBe('답:5')
  })
  it('값은 새로 확보한 실제 필기 조각을 우선 사용한다', () => {
    const plan = planHandwriting({ ...solution, title: '값' }, measure)
    expect(plan.marks.find((m) => m.text === '값')?.native).toBe(false)
  })
  it('새로 배치한 글씨가 페이지 밖으로 나가지 않는다', () => {
    const s = {
      ...solution,
      steps: ['함수의 정의역을 먼저 확인한다. '.repeat(8), ...solution.steps],
    }
    const plan = planHandwriting(s, measure)
    for (const mark of plan.marks) {
      expect(mark.x).toBeGreaterThanOrEqual(0)
      expect(mark.y).toBeGreaterThanOrEqual(0)
      expect(mark.x + mark.w).toBeLessThanOrEqual(plan.width)
      expect(mark.y + mark.h).toBeLessThanOrEqual(plan.height)
    }
  })
  it('부호와 분수 범위·지수·첨자를 구조로 보존한다', () => {
    const node = parseHandwriting('f(x)=\\frac{-2}{x-2}+a_{1}^{2}')
    expect(JSON.stringify(node)).toContain('"type":"frac"')
    expect(JSON.stringify(node)).toContain('"type":"scripts"')
    const plan = planHandwriting(
      { ...solution, steps: ['f(x)=\\frac{-2}{x-2}+a_{1}^{2}'] },
      measure,
    )
    expect(plan.marks.filter((m) => m.text === 'bar')).toHaveLength(1)
    expect(plan.marks.filter((m) => m.text === '-')).toHaveLength(2)
  })
  it('집합의 중괄호를 지우지 않는다', () => {
    const plan = planHandwriting({ ...solution, steps: ['A={1,2,3}'] }, measure)
    expect(plan.marks.map((m) => m.text).join('')).toContain('A={1,2,3}')
  })
  it('지원하는 LaTeX 기호는 뜻이 같은 문자로 옮긴다', () => {
    const plan = planHandwriting(
      { ...solution, steps: ['x\\geq0, x\\neq2, \\alpha+\\beta=1'] },
      measure,
    )
    expect(plan.marks.map((m) => m.text).join('')).toContain('x≥0,x≠2,α+β=1')
  })
  it.each([
    '\\begin{cases}x&x>0\\end{cases}',
    '\\sqrt[3]{x}',
    'x^{2',
    'x^{2}^{3}',
    '$x+1',
    '\\unknown{2}',
    'x\u202e+2',
  ])('지원하지 않거나 불완전한 식은 조합하지 않는다: %s', (line) => {
    expect(() => planHandwriting({ ...solution, steps: [line] }, measure)).toThrow()
  })
  it('수식의 내용을 실행하거나 외부 주소로 요청하지 않는다', () => {
    const plan = planHandwriting({ ...solution, steps: ['<script>alert(1)</script>'] }, measure)
    expect(plan.marks.map((m) => m.text).join('')).toContain('<script>alert(1)</script>')
  })
  it('너무 큰 결과는 일부를 잘라 내지 않고 전체 조합을 포기한다', () => {
    expect(() => planHandwriting({ ...solution, steps: ['글'.repeat(12001)] }, measure)).toThrow()
    expect(() => planHandwriting({ ...solution, steps: ['x'.repeat(1000)] }, measure)).toThrow()
  })
  it('그릴 수 없는 환경에서는 기존 AI 이미지를 쓸 수 있도록 실패 결과를 돌려준다', async () => {
    const context = vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null)
    try {
      expect(await composeNotebookSolution(solution)).toEqual({ ok: false })
    } finally {
      context.mockRestore()
    }
  })
})
