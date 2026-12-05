import { describe, expect, it, vi } from 'vitest'
import {
  parseHandwriting,
  planHandwriting,
  composeNotebookSolution,
  handwritingInkScale,
} from './handwritingComposer'
import type { NotebookSolution } from '@/api/solutionNotebook'
import setFixture from './__fixtures__/sets-notebook.json'

const measure = (text: string, em: number) => Array.from(text).length * em * 0.7
const solution: NotebookSolution = {
  title: '대입해서 계산하기',
  steps: ['a=2, b=3이므로', 'a+b=2+3=5이다.'],
  answer: '5',
  diagram: '',
}
describe('Q&A 실제 필체 조합과 손글씨 보완 글꼴', () => {
  it('화살표·숫자는 잉크 높이가 낮아도 확대하지 않고 한글 확대에도 상한을 둔다', () => {
    expect(handwritingInkScale('→', 36, 6)).toBe(1)
    expect(handwritingInkScale('3', 36, 20)).toBe(1)
    expect(handwritingInkScale('원소의', 36, 20)).toBe(1.4)
    expect(handwritingInkScale(' ', 36, 0)).toBe(1)
  })
  it('집합 문제의 모든 증명·정답과 두 그림의 정확한 라벨을 손실 없이 고정한다', () => {
    const s = setFixture as NotebookSolution
    const plan = planHandwriting(s, measure)
    expect(plan.frames.map((frame) => frame.afterStep)).toEqual([3, 6])
    expect(plan.shapes.map((shape) => shape.kind)).toEqual([
      'arrow',
      'arrow',
      'arrow',
      'ellipse',
      'ellipse',
    ])
    // Every proof section remains contiguous and in order, including both upper bounds and the witness.
    const text = plan.marks.map((mark) => mark.text).join('')
    for (const step of s.steps) expect(text).toContain(step.replace(/\s/g, ''))
    expect(
      plan.marks
        .filter((mark) => mark.answer)
        .map((mark) => mark.text)
        .join(''),
    ).toBe('답:12')
    expect(text).toContain('10→4')
    expect(text).not.toContain('4→4')
    const drawingMarks = plan.frames.map((frame) =>
      plan.marks
        .filter((mark) => mark.y >= frame.y && mark.y + mark.h <= frame.y + frame.height)
        .map((mark) => mark.text)
        .join(''),
    )
    expect(drawingMarks[0]).toContain('4710234') // Source 4,7,10 followed by destinations 2,3,4.
    expect(drawingMarks[1]).toContain('6,87,103,4,5')
    for (const [index, label] of s.drawings![0]!.labels.entries()) {
      expect(drawingMarks[0]).toContain(label.text.replace(/\s/g, ''))
      expect(index).toBeLessThan(7)
    }
    expect(
      plan.marks.every(
        (mark) =>
          mark.x >= 0 &&
          mark.y >= 0 &&
          mark.x + mark.w <= plan.width &&
          mark.y + mark.h <= plan.height,
      ),
    ).toBe(true)
    expect(plan.marks.some((mark) => !mark.native && /[0-9]/.test(mark.text))).toBe(true)
  })
  it('그림도 반복 렌더링해도 숫자·화살표·배치가 달라지지 않는다', () => {
    expect(planHandwriting(setFixture as NotebookSolution, measure)).toEqual(
      planHandwriting(setFixture as NotebookSolution, measure),
    )
  })
  it.each(['outside', 'unknown', 'overlap', 'missing-step'])(
    '잘못된 그림을 삭제하거나 추측해 고치지 않는다: %s',
    (caseName) => {
      const s = structuredClone(setFixture) as NotebookSolution
      if (caseName === 'outside') s.drawings![0]!.shapes[0]!.x2 = 999
      if (caseName === 'unknown') Object.assign(s.drawings![0]!.shapes[0]!, { kind: 'svg' })
      if (caseName === 'overlap') s.drawings![0]!.labels.push({ ...s.drawings![0]!.labels[0]! })
      if (caseName === 'missing-step') s.drawings![0]!.afterStep = 99
      expect(() => planHandwriting(s, measure)).toThrow()
    },
  )
  it('제목·모든 단계·그림 설명·정답을 순서대로 빠짐없이 배치한다', () => {
    const s = { ...solution, diagram: '그림 설명도 보존' }
    const plan = planHandwriting(s, measure)
    const text = plan.marks.map((m) => m.text).join('')
    expect(text).toBe(
      [s.title, ...s.steps, s.diagram, `답: ${s.answer}`].join('').replace(/\s/g, ''),
    )
    expect(plan.usedFallbackFont).toBe(true)
    expect(plan.marks.some((m) => m.text === '이므로' && !m.native)).toBe(true)
    expect(plan.marks.some((m) => m.text === '대입해서' && m.native)).toBe(true)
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
  it('원소의 같은 한 단어 안에서 실제 필기와 보완 글꼴을 섞지 않는다', () => {
    const plan = planHandwriting(
      { ...solution, title: '원소의', steps: ['따라서 원소의 합은 12이다.'] },
      measure,
    )
    expect(plan.marks.filter((m) => m.text === '원소의')).toHaveLength(2)
    expect(plan.marks.filter((m) => m.text === '원소의').every((m) => m.native)).toBe(true)
    expect(plan.marks.some((m) => m.text === '의' && !m.native)).toBe(false)
    expect(plan.marks.some((m) => m.text === '따라서' && !m.native)).toBe(true)
    expect(
      plan.marks
        .filter((m) => /^[0-9]$/u.test(m.text))
        .every((m) => Math.abs(m.h - m.em * 0.84) < 0.001),
    ).toBe(true)
  })
  it('LaTeX 설명 안의 한글도 글자 중간에서 필체를 바꾸지 않는다', () => {
    const plan = planHandwriting({ ...solution, steps: ['\\text{원소의} 합은 12이다.'] }, measure)
    expect(plan.marks.some((mark) => mark.text === '원소의' && mark.native)).toBe(true)
    expect(plan.marks.some((mark) => mark.text === '의' && !mark.native)).toBe(false)
  })
  it('운영에서 실패한 긴 다항식 풀이를 생략 없이 자동 줄바꿈한다', () => {
    const s = {
      title: '인수분해로 모든 실수에서의 부등식 확인하기',
      steps: [
        '조건을 정리하면 모든 실수 x에 대하여 g(x)-f(x)=x⁴+(8/3)x³+a≥0이어야 한다.',
        '특히 x=-2를 대입하면 a-16/3≥0이므로 a≥16/3이 필요하다.',
        '인수분해하면 g(x)-f(x)=(1/3)(x+2)²(3x²-4x+4)+a-16/3이다.',
        '(x+2)²≥0이고 3x²-4x+4=3(x-2/3)²+8/3>0이다. 따라서 a≥16/3이면 모든 실수 x에서 g(x)-f(x)≥0이 성립한다.',
        '결국 조건은 a≥16/3이며, 이를 만족하는 정수 a의 최솟값은 6이다.',
      ],
      answer: '③ 6',
      diagram: '',
    }
    const plan = planHandwriting(s, measure)
    expect(plan.marks.map((m) => m.text).join('')).toBe(
      [s.title, ...s.steps, `답: ${s.answer}`].join('').replace(/\s/g, ''),
    )
    for (const m of plan.marks) {
      expect(m.x + m.w).toBeLessThanOrEqual(912)
      expect(m.y + m.h).toBeLessThanOrEqual(plan.height)
    }
  })
  it('긴 등식은 연산자를 다음 줄 앞으로 옮기며 항을 보존한다', () => {
    const term = 'a_{123}^{2}'
    const plan = planHandwriting(
      { ...solution, title: '확인', steps: [Array(14).fill(term).join('+')] },
      measure,
    )
    const plus = plan.marks.filter((m) => m.text === '+')
    expect(plus).toHaveLength(13)
    expect(plus.some((m) => m.x === 48)).toBe(true)
    expect(plan.marks.filter((m) => m.text === 'a')).toHaveLength(14)
    expect(plan.marks.every((m) => m.x + m.w <= 912)).toBe(true)
  })
  it('반복된 분수·근호·지수 구조는 줄을 바꿔도 잘리거나 사라지지 않는다', () => {
    const expression = Array(8).fill('\\frac{-2}{x-2}+\\sqrt{x^{2}+1}').join('=')
    const plan = planHandwriting({ ...solution, title: '확인', steps: [expression] }, measure)
    expect(plan.marks.filter((m) => m.text === 'bar')).toHaveLength(16)
    expect(plan.marks.filter((m) => m.text === 'root')).toHaveLength(8)
    expect(plan.marks.filter((m) => m.text === '=')).toHaveLength(7)
    expect(plan.marks.every((m) => m.x + m.w <= 912)).toBe(true)
  })
  it('연산자가 없는 긴 곱도 숫자와 지수의 내부를 자르지 않고 넘긴다', () => {
    const expression = '(12345x^{2})(67890y^{3})'.repeat(4)
    const plan = planHandwriting({ ...solution, title: '확인', steps: [expression] }, measure)
    expect(plan.marks.map((m) => m.text).join('')).toContain('(12345x2)(67890y3)'.repeat(4))
    expect(plan.marks.every((m) => m.x + m.w <= 912)).toBe(true)
  })
  it('한 줄보다 큰 분수 자체는 분자·분모를 임의로 쪼개지 않는다', () => {
    expect(() =>
      planHandwriting({ ...solution, steps: ['\\frac{' + 'x+'.repeat(100) + '1}{2}'] }, measure),
    ).toThrow()
  })
  it('유니코드 지수도 바로 앞의 괄호에서 떨어져 다음 줄로 가지 않는다', () => {
    const plan = planHandwriting(
      { ...solution, title: '확인', steps: ['(12345x)²'.repeat(6)] },
      measure,
    )
    const powers = plan.marks.filter((m) => m.text === '²')
    expect(powers).toHaveLength(6)
    for (const power of powers) {
      const previous = plan.marks[plan.marks.indexOf(power) - 1]!
      expect(previous.text).toBe(')')
      expect(power.y).toBeLessThan(previous.y + previous.h)
      expect(power.y + power.h).toBeGreaterThan(previous.y)
      expect(previous.x).toBeLessThan(power.x)
    }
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
