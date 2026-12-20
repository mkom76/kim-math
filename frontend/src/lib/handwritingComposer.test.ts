import { describe, expect, it, vi } from 'vitest'
import { planHandwriting, composeNotebookSolution, missingHandwriting } from './handwritingComposer'
import type { NotebookSolution } from '@/api/solutionNotebook'
import setFixture from './__fixtures__/sets-notebook.json'
import inkAtlas from '@/assets/handwriting/glyphs.json'
import logicFixture from './__fixtures__/reverse-implication-notebook.json'
import rationalFixture from './__fixtures__/rational-symmetry-notebook.json'

const solution: NotebookSolution = {
  title: '값',
  steps: ['a=2, b=3이므로', 'a+b=2+3=5이다.'],
  answer: '5',
  diagram: '',
}
// Layout regression data only. The complete prose proof remains in setFixture, unchanged.
const availableSet: NotebookSolution = {
  title: '집합',
  answer: '12',
  diagram: setFixture.diagram,
  steps: [
    'C=A∩B, D=B-A, |C|=2, |D|=3, C∩D=∅. q+3≤10 ⇒ q≤7.',
    'p∈{1,4,7,10}, p=1 ⇒ 1∈C∩D. C⊆{4,7,10}.',
    '4→2, 7→3, 10→4. C={4,7} ⇒ D={1,2,3} ⇒ 1+2+3=6.',
    'C={7,10} ⇒ {3,4}⊆D, {6,7}⊆A. D⊆{1,2,3,4,5} ⇒ 3+4+5≤12.',
    'A={6,7,8,10}, B={3,4,5,7,10} ⇒ C={7,10}, D={3,4,5}.',
    '7→3, 10→4; 3→6, 4→7, 5→8. 3+4+5=12.',
  ],
  drawings: (setFixture as NotebookSolution).drawings!.map((drawing, i) => ({
    ...drawing,
    labels: drawing.labels.map((label, index) =>
      index === 0 ? { ...label, text: i === 0 ? 'C→D: (p+2)/3' : 'A와 B' } : label,
    ),
  })),
}
describe('일반 글꼴 없는 선생님 필기 조합', () => {
  it('핵심 개념에만 형광펜과 굵은 필기를 쓰고 정답은 별도 테두리로 표시한다', () => {
    const input = rationalFixture as NotebookSolution
    const before = JSON.stringify(input)
    const plain = planHandwriting(input, undefined, { highlight: false })
    const highlighted = planHandwriting(input)
    expect(highlighted.marks.map(({ bold: _bold, ...mark }) => mark)).toEqual(plain.marks)
    expect(
      highlighted.marks
        .filter((mark) => mark.bold)
        .map((mark) => mark.text)
        .join(''),
    ).toBe('두대칭축의교점이중심이다.')
    expect(highlighted.shapes).toEqual(plain.shapes)
    expect([highlighted.width, highlighted.height]).toEqual([plain.width, plain.height])
    expect(plain.highlights).toEqual([])
    expect(highlighted.highlights.map((band) => band.text)).toEqual([
      '두 대칭축의 교점이 중심이다.',
    ])
    expect(highlighted.answerBoxes).toHaveLength(1)
    expect(highlighted.answerBoxes).toEqual(plain.answerBoxes)
    expect(highlighted.marks.filter((mark) => mark.answer).every((mark) => !mark.bold)).toBe(true)
    expect(
      highlighted.highlights.every(
        (band) =>
          band.w > 0 &&
          band.h > 0 &&
          band.x >= 0 &&
          band.y >= 0 &&
          band.x + band.w <= highlighted.width &&
          band.y + band.h <= highlighted.height,
      ),
    ).toBe(true)
    expect(JSON.stringify(input)).toBe(before)
  })
  it('개념 문장이 없는 풀이에서는 계산 결과를 임의로 핵심 개념으로 강조하지 않는다', () => {
    const input = {
      ...solution,
      steps: ['따라서 f(x)=7+\\frac{k}{x-3}이다.', 'k=16이다.'],
      answer: '-1',
    }
    expect(planHandwriting(input).highlights).toEqual([])
    expect(planHandwriting(input).answerBoxes).toHaveLength(1)
  })
  it('정답 박스는 분자·분모·분수선을 모두 감싸고 따라서 기호는 밖에 둔다', () => {
    const plan = planHandwriting({ ...solution, answer: '\\frac{1}{2}' })
    const box = plan.answerBoxes[0]!
    const answer = plan.marks.filter((mark) => mark.answer && mark.text !== '∴')
    expect(answer.map((mark) => mark.text)).toEqual(['1', '2', 'bar'])
    expect(
      answer.every(
        (mark) =>
          mark.x > box.x &&
          mark.y > box.y &&
          mark.x + mark.w < box.x + box.w &&
          mark.y + mark.h < box.y + box.h,
      ),
    ).toBe(true)
    expect(plan.marks.find((mark) => mark.text === '∴')!.x).toBeLessThan(box.x)
    expect(box.x + box.w).toBeLessThan(plan.width)
    expect(box.y + box.h).toBeLessThan(plan.height)
  })
  it('강조한 분수의 분자·분모·분수선에만 같은 굵기 강조를 적용한다', () => {
    const text = 'f(x)=7+\\frac{k}{x-3}'
    const input = { ...rationalFixture, steps: [text, 'k=16이다.'] } as NotebookSolution
    const plan = planHandwriting(input, undefined, { emphasis: [{ step: 1, text }] })
    expect(plan.marks.find((mark) => mark.text === 'bar')?.bold).toBe(true)
    expect(
      plan.marks
        .filter((mark) => mark.bold && !mark.answer)
        .map((mark) => mark.text)
        .join(''),
    ).toBe('f(x)=7+kx-3bar')
    const disabled = planHandwriting(input, undefined, { highlight: false })
    expect(disabled.marks.every((mark) => !mark.bold)).toBe(true)
  })
  it('줄바꿈된 긴 수식의 형광펜도 각 줄 안에서 나누고 그림은 건드리지 않는다', () => {
    const expression = 'x+1=x+1=x+1=x+1=x+1=x+1=x+1=x+1=x+1=x+1=x+1=x+1'
    const input = { ...solution, steps: [expression] }
    const plan = planHandwriting(input, undefined, { emphasis: [{ step: 1, text: expression }] })
    const bands = plan.highlights.filter((band) => band.step === 1)
    expect(bands.length).toBeGreaterThan(1)
    expect(new Set(bands.map((band) => band.y)).size).toBe(bands.length)
    expect(bands.every((band) => band.x >= 0 && band.x + band.w <= plan.width)).toBe(true)
    const set = planHandwriting(setFixture as NotebookSolution)
    expect(
      set.highlights.every(
        (band) =>
          !set.frames.some((frame) => band.y < frame.y + frame.height && band.y + band.h > frame.y),
      ),
    ).toBe(true)
  })
  it('새 단어 필기로 유리함수 해설의 문장·분수·정답을 빠짐없이 조합한다', () => {
    const before = JSON.stringify(rationalFixture)
    expect(missingHandwriting(rationalFixture as NotebookSolution)).toEqual([])
    const plan = planHandwriting(rationalFixture as NotebookSolution)
    const text = plan.marks
      .filter((mark) => mark.text !== 'bar')
      .map((mark) => mark.text)
      .join('')
    for (const paragraph of [rationalFixture.title, ...rationalFixture.steps])
      expect(text).toContain(
        paragraph.replace(/\\frac\{([^{}]*)\}\{([^{}]*)\}/g, '$1$2').replace(/\s/g, ''),
      )
    for (const word of ['함수', '대칭축', '교점', '중심', '근'])
      expect(
        plan.marks.some((mark) => mark.text === word),
        word,
      ).toBe(true)
    expect(plan.marks.filter((mark) => mark.text === 'bar')).toHaveLength(2)
    expect(
      plan.marks
        .filter((mark) => mark.answer)
        .map((mark) => mark.text)
        .join(''),
    ).toBe('∴②-1')
    expect(
      plan.marks.every(
        (mark) =>
          mark.x >= 0 &&
          mark.y >= 0 &&
          mark.x + mark.w <= plan.width &&
          mark.y + mark.h <= plan.height,
      ),
    ).toBe(true)
    expect(plan.usedFallbackFont).toBe(false)
    expect(JSON.stringify(rationalFixture)).toBe(before)
  })
  it('새로 쓴 글자가 오래된 단어 이미지에 가려지지 않는다', () => {
    const fresh = Array.from('므동와된모q시')
    const text =
      'q의 분모가 0이므로 두 조건은 동시에 성립하지 않는다. A와 B가 모두 조건을 만족하면 된다.'
    const input = { ...solution, steps: [text] }
    expect(missingHandwriting(input)).toEqual([])
    const plan = planHandwriting(input)
    for (const glyph of fresh)
      expect(
        plan.marks.some((mark) => mark.text === glyph),
        glyph,
      ).toBe(true)
    expect(
      Object.keys(inkAtlas).filter(
        (key) => key.length > 1 && fresh.some((glyph) => key.includes(glyph)),
      ),
    ).toEqual([])
    expect(plan.marks.map((mark) => mark.text).join('')).toContain(text.replace(/\s/g, ''))
  })
  it('추가 필기로 새 명제 문제의 한글 설명·수식·두 경우를 빠짐없이 배치한다', () => {
    const before = JSON.stringify(logicFixture)
    expect(missingHandwriting(logicFixture as NotebookSolution)).toEqual([])
    const plan = planHandwriting(logicFixture as NotebookSolution)
    const text = plan.marks.map((mark) => mark.text).join('')
    for (const paragraph of [logicFixture.title, ...logicFixture.steps])
      expect(text).toContain(paragraph.replace(/\s/g, ''))
    for (const drawing of logicFixture.drawings)
      for (const label of drawing.labels) expect(text).toContain(label.text.replace(/\s/g, ''))
    for (const glyph of Array.from('역구간참야까개'))
      expect(
        plan.marks.some((mark) => mark.text === glyph),
        glyph,
      ).toBe(true)
    expect(plan.frames.map((frame) => frame.afterStep)).toEqual([4])
    expect(
      plan.marks
        .filter((mark) => mark.answer)
        .map((mark) => mark.text)
        .join(''),
    ).toBe('∴③18')
    expect(plan.usedFallbackFont).toBe(false)
    expect(JSON.stringify(logicFixture)).toBe(before)
  })
  it('모든 신규·기존 조각이 같은 굵기·잡티 보정 단계를 거친다', () => {
    for (const [text, glyph] of Object.entries(inkAtlas)) {
      expect(glyph.inkVersion, text).toBe(1)
      expect(glyph.src, text).toMatch(/^data:image\/png;base64,/)
      expect(glyph.padX, text).toBeGreaterThan(0)
      expect(glyph.padY, text).toBeGreaterThan(0)
    }
  })
  it('부족한 글자를 일반 글꼴로 채우지 않고 정확한 목록을 반환한다', async () => {
    const context = vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null)
    try {
      const result = await composeNotebookSolution({ ...solution, steps: ['꿍쨩꿍'] })
      expect(result).toEqual({ ok: false, missingGlyphs: ['꿍', '쨩'] })
      expect(context).not.toHaveBeenCalled()
    } finally {
      context.mockRestore()
    }
  })
  it('추가 필기 18자로 집합 해설 원문 전체와 두 그림을 일반 글꼴 없이 배치한다', () => {
    const before = JSON.stringify(setFixture)
    expect(missingHandwriting(setFixture as NotebookSolution)).toEqual([])
    const plan = planHandwriting(setFixture as NotebookSolution)
    const text = plan.marks.map((mark) => mark.text).join('')
    for (const section of [setFixture.title, ...setFixture.steps])
      expect(text).toContain(section.replace(/\s/g, ''))
    for (const drawing of setFixture.drawings)
      for (const label of drawing.labels) expect(text).toContain(label.text.replace(/\s/g, ''))
    expect(text).toContain('10→4')
    expect(text).not.toContain('4→4')
    expect(plan.frames.map((frame) => frame.afterStep)).toEqual([3, 6])
    expect(plan.shapes.filter((shape) => shape.kind === 'ellipse')).toHaveLength(2)
    expect(
      plan.marks
        .filter((mark) => mark.answer)
        .map((mark) => mark.text)
        .join(''),
    ).toBe('∴12')
    expect(
      plan.marks.every(
        (mark) =>
          !mark.native &&
          mark.x >= 0 &&
          mark.y >= 0 &&
          mark.x + mark.w <= plan.width &&
          mark.y + mark.h <= plan.height,
      ),
    ).toBe(true)
    expect(plan.usedFallbackFont).toBe(false)
    expect(JSON.stringify(setFixture)).toBe(before)
  })
  it('기존 자료에서 찾은 집합·원소·대문자·한글은 모두 필기 조각을 사용한다', () => {
    const plan = planHandwriting({
      ...solution,
      title: '집합',
      steps: ['원소의 합은 12이다. A B C D p q 조건 만족'],
    })
    expect(plan.usedFallbackFont).toBe(false)
    expect(plan.marks.every((mark) => !mark.native)).toBe(true)
    expect(plan.marks.some((mark) => mark.text === '원소')).toBe(true)
    expect(plan.marks.some((mark) => mark.text === '만족')).toBe(true)
  })
  it('제목·모든 단계·정답을 빠짐없이 배치하며 글꼴 치수를 측정하지 않는다', () => {
    const measure = vi.fn(() => {
      throw Error('font disabled')
    })
    const plan = planHandwriting(solution, measure)
    expect(plan.marks.map((m) => m.text).join('')).toBe(
      [solution.title, ...solution.steps, '∴ ' + solution.answer].join('').replace(/\s/g, ''),
    )
    expect(
      plan.marks
        .filter((m) => m.answer)
        .map((m) => m.text)
        .join(''),
    ).toBe('∴5')
    expect(measure).not.toHaveBeenCalled()
  })
  it('확보한 자료만 쓰는 집합 수식·두 도식의 내용과 위치를 보존한다', () => {
    const plan = planHandwriting(availableSet)
    expect(plan.frames.map((frame) => frame.afterStep)).toEqual([3, 6])
    expect(plan.shapes.map((shape) => shape.kind)).toEqual([
      'arrow',
      'arrow',
      'arrow',
      'ellipse',
      'ellipse',
    ])
    const text = plan.marks.map((m) => m.text).join('')
    for (const step of availableSet.steps) expect(text).toContain(step.replace(/\s/g, ''))
    expect(text).toContain('10→4')
    expect(text).not.toContain('4→4')
    expect(
      plan.marks
        .filter((m) => m.answer)
        .map((m) => m.text)
        .join(''),
    ).toBe('∴12')
    for (const frame of plan.frames) {
      const labels = plan.marks
        .filter((m) => m.y >= frame.y && m.y + m.h <= frame.y + frame.height)
        .map((m) => m.text)
        .join('')
      for (const label of availableSet.drawings!.find((d) => d.afterStep === frame.afterStep)!
        .labels)
        expect(labels).toContain(label.text.replace(/\s/g, ''))
    }
    expect(
      plan.marks.every(
        (m) => m.x >= 0 && m.y >= 0 && m.x + m.w <= plan.width && m.y + m.h <= plan.height,
      ),
    ).toBe(true)
  })
  it.each(['outside', 'unknown', 'overlap', 'missing-step'])(
    '부정확한 도식을 생략하거나 추측하지 않는다: %s',
    (caseName) => {
      const s = structuredClone(availableSet)
      if (caseName === 'outside') s.drawings![0]!.shapes[0]!.x2 = 999
      if (caseName === 'unknown') Object.assign(s.drawings![0]!.shapes[0]!, { kind: 'svg' })
      if (caseName === 'overlap') s.drawings![0]!.labels.push({ ...s.drawings![0]!.labels[0]! })
      if (caseName === 'missing-step') s.drawings![0]!.afterStep = 99
      expect(() => planHandwriting(s)).toThrow()
    },
  )
  it('값은 실제 필기 자산을 사용한다', () => {
    expect(planHandwriting(solution).marks.find((m) => m.text === '값')?.native).toBe(false)
  })
  it('긴 등식의 항·숫자·연산자를 잃지 않고 자동 줄바꿈한다', () => {
    const plan = planHandwriting({ ...solution, steps: [Array(14).fill('a_{123}^{2}').join('+')] })
    const plus = plan.marks.filter((m) => m.text === '+')
    expect(plus).toHaveLength(13)
    expect(plus.some((m) => m.x === 48)).toBe(true)
    expect(plan.marks.filter((m) => m.text === 'a')).toHaveLength(14)
    expect(plan.marks.every((m) => m.x + m.w <= 912)).toBe(true)
  })
  it('분수·근호·지수·첨자와 반복 구조가 잘리지 않는다', () => {
    const expression = Array(8).fill('\\frac{-2}{x-2}+\\sqrt{x^{2}+1}').join('=')
    const plan = planHandwriting({ ...solution, steps: [expression] })
    expect(plan.marks.filter((m) => m.text === 'bar')).toHaveLength(16)
    expect(plan.marks.filter((m) => m.text === 'root')).toHaveLength(8)
    expect(plan.marks.filter((m) => m.text === '=')).toHaveLength(7)
    expect(plan.marks.every((m) => m.x + m.w <= 912)).toBe(true)
  })
  it('숫자 내부와 붙어 있는 유니코드 지수를 나눠서 줄바꿈하지 않는다', () => {
    const plan = planHandwriting({ ...solution, steps: ['(12345x)²'.repeat(6)] })
    const powers = plan.marks.filter((m) => m.text === '²')
    expect(powers).toHaveLength(6)
    for (const power of powers) {
      const previous = plan.marks[plan.marks.indexOf(power) - 1]!
      expect(previous.text).toBe(')')
      expect(previous.x).toBeLessThan(power.x)
      expect(power.y).toBeLessThan(previous.y + previous.h)
    }
  })
  it('집합 괄호와 수학 기호는 글꼴 대신 고정한 선으로 그린다', () => {
    const plan = planHandwriting({
      ...solution,
      steps: ['A={1,2,3}, B={2,3}, B⊆A, 2∈A, C=A∩B, C≠∅, 10→4'],
    })
    expect(plan.marks.map((m) => m.text).join('')).toContain('A={1,2,3}')
    expect(plan.marks.every((m) => !m.native)).toBe(true)
  })
  it('LaTeX 설명의 실제 단어 조각과 지원하는 수학 별칭을 보존한다', () => {
    const plan = planHandwriting({
      ...solution,
      steps: ['\\text{원소의} A\\cap B, x\\geq0, x\\neq2, \\alpha+\\beta=1'],
    })
    const text = plan.marks.map((m) => m.text).join('')
    expect(text).toContain('원소의A∩B,x≥0,x≠2,α+β=1')
    expect(plan.marks.some((m) => m.text === '원소')).toBe(true)
  })
  it('단독으로 한 줄보다 큰 분수는 임의로 쪼개지 않는다', () => {
    expect(() =>
      planHandwriting({ ...solution, steps: ['\\frac{' + 'x+'.repeat(100) + '1}{2}'] }),
    ).toThrow()
  })
  it.each([
    '\\begin{cases}x&x>0\\end{cases}',
    '\\sqrt[3]{x}',
    'x^{2',
    'x^{2}^{3}',
    '$x+1',
    '\\unknown{2}',
    'x\u202e+2',
  ])('지원하지 않는 문법은 실행하거나 일부만 그리지 않는다: %s', (text) => {
    expect(() => planHandwriting({ ...solution, steps: [text] })).toThrow()
  })
  it('글자에 없는 명령문을 실행하거나 외부로 요청하지 않는다', async () => {
    const fetch = vi.fn()
    vi.stubGlobal('fetch', fetch)
    try {
      const result = await composeNotebookSolution({
        ...solution,
        steps: ['<script>alert(1)</script>'],
      })
      expect(result.ok).toBe(false)
      expect(fetch).not.toHaveBeenCalled()
    } finally {
      vi.unstubAllGlobals()
    }
  })
  it('큰 결과는 잘라내지 않고 조합을 중단한다', () => {
    expect(() => planHandwriting({ ...solution, steps: ['가'.repeat(12001)] })).toThrow()
    expect(() => planHandwriting({ ...solution, steps: ['x'.repeat(1000)] })).toThrow()
  })
  it('Canvas가 없는 환경에서는 대체 글꼴을 시도하지 않는다', async () => {
    const context = vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null)
    try {
      expect(await composeNotebookSolution(solution)).toEqual({ ok: false })
    } finally {
      context.mockRestore()
    }
  })
  it('완성 가능한 이미지도 FontFace·fillText·measureText를 전혀 사용하지 않는다', async () => {
    const context = {
      scale: vi.fn(),
      fillRect: vi.fn(),
      beginPath: vi.fn(),
      ellipse: vi.fn(),
      moveTo: vi.fn(),
      lineTo: vi.fn(),
      stroke: vi.fn(),
      strokeRect: vi.fn(),
      drawImage: vi.fn(),
      fillText: vi.fn(() => {
        throw Error('font disabled')
      }),
      strokeText: vi.fn(() => {
        throw Error('font disabled')
      }),
      measureText: vi.fn(() => {
        throw Error('font disabled')
      }),
    }
    const ctx = vi
      .spyOn(HTMLCanvasElement.prototype, 'getContext')
      .mockReturnValue(context as unknown as CanvasRenderingContext2D)
    const toBlob = vi
      .spyOn(HTMLCanvasElement.prototype, 'toBlob')
      .mockImplementation((callback) => callback(new Blob(['pixels'], { type: 'image/png' })))
    const font = vi.fn(() => {
      throw Error('font disabled')
    })
    vi.stubGlobal('FontFace', font)
    vi.stubGlobal(
      'Image',
      class {
        complete = true
        naturalWidth = 1
        src = ''
        onload: unknown
        onerror: unknown
      },
    )
    try {
      const result = await composeNotebookSolution(setFixture as NotebookSolution)
      expect(result).toMatchObject({ ok: true, usedFallbackFont: false })
      expect(font).not.toHaveBeenCalled()
      expect(context.fillText).not.toHaveBeenCalled()
      expect(context.measureText).not.toHaveBeenCalled()
      expect(context.drawImage).toHaveBeenCalled()
      expect(context.ellipse).toHaveBeenCalledTimes(2)
    } finally {
      ctx.mockRestore()
      toBlob.mockRestore()
      vi.unstubAllGlobals()
    }
  })
})
