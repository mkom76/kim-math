import atlas from '@/assets/handwriting/glyphs.json'
import { mathStrokes } from './handwritingMathStrokes'
import type { NotebookDrawing, NotebookSolution } from '@/api/solutionNotebook'

interface Glyph {
  src: string
  w: number
  h: number
  height: number
  baseline: number
  padX: number
  padY: number
  kind?: string
  inkVersion: number
}
const glyphs: Record<string, Glyph> = { ...atlas }
glyphs['−'] = glyphs['-']!
for (const [index, text] of Array.from('⁰¹²³⁴⁵⁶⁷⁸⁹').entries())
  glyphs[text] = { ...glyphs[String(index)]!, height: 0.5, baseline: 1.03 }
type Node =
  | { type: 'glyph'; text: string }
  | { type: 'space' }
  | { type: 'row'; children: Node[] }
  | { type: 'frac'; num: Node; den: Node }
  | { type: 'sqrt'; body: Node }
  | { type: 'scripts'; base: Node; sup?: Node; sub?: Node }
export interface Mark {
  text: string
  x: number
  y: number
  w: number
  h: number
  em: number
  native: boolean
  answer?: boolean
  bold?: boolean
}
interface Box {
  w: number
  a: number
  d: number
  marks: Mark[]
}
export interface HandwritingOptions {
  highlight?: boolean
  emphasis?: readonly { step: number; text: string }[]
}
interface HighlightBand {
  x: number
  y: number
  w: number
  h: number
  step: number
  text: string
}

function keyConcepts(solution: NotebookSolution) {
  // Prefer an early conceptual statement. Calculated equalities and values are not
  // treated as concepts; explicit emphasis can select a different passage.
  for (const [index, step] of solution.steps.slice(0, -1).entries()) {
    for (const sentence of step.split(/(?<=[.!?])\s+|\n/u)) {
      const text = sentence.trim()
      if (
        text.length <= 120 &&
        (text.match(/[가-힣]/gu)?.length ?? 0) >= 4 &&
        /(?:이다|같다|성립한다|필요하다)[.!]?$/u.test(text) &&
        !/[\d=<>≤≥]/u.test(text)
      )
        return [{ step: index + 1, text }]
    }
  }
  return []
}
type Measure = (text: string, em: number) => number
const symbols: Record<string, string> = {
  le: '≤',
  leq: '≤',
  ge: '≥',
  geq: '≥',
  ne: '≠',
  neq: '≠',
  pm: '±',
  times: '×',
  cdot: '·',
  div: '÷',
  to: '→',
  Rightarrow: '⇒',
  in: '∈',
  notin: '∉',
  infty: '∞',
  alpha: 'α',
  beta: 'β',
  gamma: 'γ',
  theta: 'θ',
  pi: 'π',
  cap: '∩',
  cup: '∪',
  subset: '⊂',
  subseteq: '⊆',
  emptyset: '∅',
  setminus: '−',
}
const phrases = Object.keys(glyphs)
  .filter((key) => glyphs[key]?.kind === 'phrase')
  .sort((a, b) => b.length - a.length)
const fail = () => {
  throw new Error('unsupported-composition')
}

// Only a bounded math grammar is interpreted; unsupported structures retain verified text.
export function parseHandwriting(text: string): Node {
  if (
    text.length > 12000 ||
    /[\u0000-\u0008\u000b\u000c\u000e-\u001f\u202a-\u202e\u2066-\u2069]/u.test(text)
  )
    fail()
  // These delimiters affect typesetting only. A dangling math delimiter is rejected.
  const dollars = (text.match(/\$/g) || []).length
  if (dollars % 2) fail()
  text = text
    .replace(/\$/g, '')
    .replace(/\\\(/g, '')
    .replace(/\\\)/g, '')
    .replace(/\\\[/g, '')
    .replace(/\\\]/g, '')
  let i = 0
  function group(depth: number): Node {
    while (text[i] === ' ') i++
    if (text[i++] !== '{') return fail()
    const children = sequence('}', depth + 1)
    if (!children.length) return fail()
    return { type: 'row', children }
  }
  function atom(depth: number): Node {
    if (depth > 12 || i >= text.length) return fail()
    const phrase = phrases.find((key) => text.startsWith(key, i))
    if (phrase) {
      i += phrase.length
      return { type: 'glyph', text: phrase }
    }
    const c = String.fromCodePoint(text.codePointAt(i)!)
    i += c.length
    if (/\s/u.test(c)) return { type: 'space' }
    if (c === '{')
      return {
        type: 'row',
        children: [
          { type: 'glyph', text: '{' },
          ...sequence('}', depth + 1),
          { type: 'glyph', text: '}' },
        ],
      }
    if (c === '\\') {
      if ('{}|'.includes(text[i] || '\0')) return { type: 'glyph', text: text[i++]! }
      const command = /^[a-zA-Z]+/.exec(text.slice(i))?.[0]
      if (!command) return fail()
      i += command.length
      if (command === 'frac' || command === 'dfrac' || command === 'tfrac')
        return { type: 'frac', num: group(depth), den: group(depth) }
      if (command === 'sqrt') return { type: 'sqrt', body: group(depth) }
      if (command === 'text') {
        while (text[i] === ' ') i++
        if (text[i++] !== '{') return fail()
        const end = text.indexOf('}', i)
        if (end < 0 || /[{}\\]/.test(text.slice(i, end))) return fail()
        const literal = text.slice(i, end)
        const children: Node[] = []
        let at = 0
        while (at < literal.length) {
          const phrase = phrases.find((key) => literal.startsWith(key, at))
          if (phrase) {
            children.push({ type: 'glyph', text: phrase })
            at += phrase.length
          } else {
            const c = String.fromCodePoint(literal.codePointAt(at)!)
            at += c.length
            children.push(/\s/u.test(c) ? { type: 'space' } : { type: 'glyph', text: c })
          }
        }
        i = end + 1
        return { type: 'row', children }
      }
      const symbol = symbols[command]
      if (symbol) return { type: 'glyph', text: symbol }
      return fail()
    }
    if (c === '}') return fail()
    return { type: 'glyph', text: c }
  }
  function sequence(stop: string | undefined, depth: number): Node[] {
    if (depth > 12) return fail()
    const children: Node[] = []
    while (i < text.length && text[i] !== stop) {
      if (text[i] === '^' || text[i] === '_') {
        const key = text[i++] === '^' ? 'sup' : 'sub'
        const previous = children.pop()
        if (!previous || previous.type === 'space') return fail()
        const node =
          previous.type === 'scripts' ? previous : { type: 'scripts' as const, base: previous }
        if (node[key]) return fail()
        node[key] = text[i] === '{' ? group(depth) : atom(depth + 1)
        children.push(node)
      } else children.push(atom(depth))
    }
    if (stop) {
      if (text[i] !== stop) return fail()
      i++
    }
    return children
  }
  return { type: 'row', children: sequence(undefined, 0) }
}

function shifted(box: Box, x: number, y: number): Mark[] {
  return box.marks.map((m) => ({ ...m, x: m.x + x, y: m.y + y }))
}
function layout(node: Node, em: number, measure: Measure): Box {
  if (node.type === 'space') return { w: em * 0.36, a: 0, d: 0, marks: [] }
  if (node.type === 'glyph') {
    const glyph = glyphs[node.text] || mathStrokes[node.text]
    if (glyph) {
      const inkScale = /^[A-Za-z0-9]$/u.test(node.text) ? 0.84 / glyph.height : 1
      const h = glyph.height * em * inkScale,
        w = (h * glyph.w) / glyph.h,
        a = /^[A-Za-z0-9]$/u.test(node.text) ? 0.79 * em : glyph.baseline * em
      return { w, a, d: h - a, marks: [{ text: node.text, x: 0, y: -a, w, h, em, native: false }] }
    }
    throw new MissingHandwritingError([node.text])
  }
  if (node.type === 'row') {
    let w = 0,
      a = 0,
      d = 0
    const marks: Mark[] = []
    for (const child of node.children) {
      const b = layout(child, em, measure)
      marks.push(...shifted(b, w, 0))
      w += b.w + em * 0.1
      a = Math.max(a, b.a)
      d = Math.max(d, b.d)
    }
    return { w: Math.max(0, w - (node.children.length ? em * 0.1 : 0)), a, d, marks }
  }
  if (node.type === 'frac') {
    const n = layout(node.num, em * 0.78, measure),
      d = layout(node.den, em * 0.78, measure),
      w = Math.max(n.w, d.w) + em * 0.32,
      axis = -em * 0.36,
      sep = em * 0.18
    const ny = axis - sep - n.d,
      dy = axis + sep + d.a
    return {
      w,
      a: n.a - ny,
      d: dy + d.d,
      marks: [
        ...shifted(n, (w - n.w) / 2, ny),
        ...shifted(d, (w - d.w) / 2, dy),
        { text: 'bar', x: 0, y: axis - em * 0.022, w, h: em * 0.055, em, native: false },
      ],
    }
  }
  if (node.type === 'sqrt') {
    const b = layout(node.body, em, measure),
      h = b.a + b.d + em * 0.22,
      hook = em * 0.38
    return {
      w: b.w + hook + em * 0.1,
      a: b.a + em * 0.22,
      d: b.d,
      marks: [
        { text: 'root', x: 0, y: -b.a - em * 0.22, w: hook, h, em, native: false },
        ...shifted(b, hook + em * 0.04, 0),
        {
          text: 'bar',
          x: hook * 0.65,
          y: -b.a - em * 0.21,
          w: b.w + hook * 0.45,
          h: em * 0.045,
          em,
          native: false,
        },
      ],
    }
  }
  const b = layout(node.base, em, measure),
    marks = [...b.marks]
  let w = b.w,
    a = b.a,
    d = b.d
  for (const key of ['sup', 'sub'] as const)
    if (node[key]) {
      const script = layout(node[key], em * 0.56, measure),
        y = key === 'sup' ? -Math.max(em * 0.67, b.a * 0.8) : Math.max(em * 0.4, b.d + em * 0.2)
      marks.push(...shifted(script, b.w + em * 0.035, y))
      w = Math.max(w, b.w + em * 0.035 + script.w)
      a = Math.max(a, script.a - y)
      d = Math.max(d, script.d + y)
    }
  return { w, a, d, marks }
}
function isBreak(node: Node) {
  return node.type === 'space' || (node.type === 'glyph' && /[가-힣]/u.test(node.text))
}

const operator = (node: Node) => node.type === 'glyph' && /^[=+−\-±×·÷<>≤≥≠⇒→]$/u.test(node.text)

// Prefer a new line before an operator. Never divide a fraction, root or scripted base.
function mathTerms(nodes: Node[]): Node[][] {
  const terms: Node[][] = []
  let term: Node[] = []
  for (const node of nodes) {
    const previous = term.at(-1)
    const unary =
      !previous ||
      operator(previous) ||
      (previous.type === 'glyph' && /^[([{,]$/u.test(previous.text))
    if (operator(node) && !unary) {
      terms.push(term)
      term = []
    }
    term.push(node)
  }
  if (term.length) terms.push(term)
  return terms
}

function mathAtoms(nodes: Node[]): Node[][] {
  const atoms: Node[][] = []
  for (const node of nodes) {
    const previous = atoms.at(-1)
    const last = previous?.at(-1)
    // Keep numbers/identifiers intact, including Unicode exponents generated by the solver.
    const word = node.type === 'glyph' && /^[\p{L}\p{N}.]$/u.test(node.text)
    const sameWord = last?.type === 'glyph' && /^[\p{L}\p{N}.]$/u.test(last.text)
    const exponent = node.type === 'glyph' && /^[⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁽⁾]$/u.test(node.text)
    if (previous && ((word && sameWord) || exponent)) previous.push(node)
    else atoms.push([node])
  }
  return atoms
}

class MissingHandwritingError extends Error {
  constructor(readonly missingGlyphs: string[]) {
    super('missing-teacher-handwriting')
  }
}
export function missingHandwriting(solution: NotebookSolution): string[] {
  const missing = new Set<string>()
  function visit(node: Node) {
    if (node.type === 'glyph') {
      if (!glyphs[node.text] && !mathStrokes[node.text]) missing.add(node.text)
    } else if (node.type === 'row') node.children.forEach(visit)
    else if (node.type === 'frac') {
      visit(node.num)
      visit(node.den)
    } else if (node.type === 'sqrt') visit(node.body)
    else if (node.type === 'scripts') {
      visit(node.base)
      if (node.sup) visit(node.sup)
      if (node.sub) visit(node.sub)
    }
  }
  const texts = [
    solution.title,
    ...solution.steps,
    `∴ ${solution.answer}`,
    ...(solution.drawings?.length
      ? solution.drawings.flatMap((d) => d.labels.map((l) => l.text))
      : [solution.diagram || '']),
  ]
  for (const text of texts) visit(parseHandwriting(text))
  return Array.from(missing).sort()
}
export function planHandwriting(
  solution: NotebookSolution,
  measure: Measure = () => {
    throw new Error('font-rendering-disabled')
  },
  options: HandwritingOptions = {},
) {
  if (
    !solution ||
    !Array.isArray(solution.steps) ||
    !solution.steps.length ||
    solution.steps.length > 30 ||
    typeof solution.title !== 'string' ||
    typeof solution.answer !== 'string' ||
    !solution.answer.trim() ||
    solution.steps.some((step) => typeof step !== 'string')
  )
    return fail()
  const missing = missingHandwriting(solution)
  if (missing.length) throw new MissingHandwritingError(missing)
  const drawings = solution.drawings ?? []
  if (!Array.isArray(drawings) || drawings.length > 3) return fail()
  const sections = [
    { text: solution.title, step: 0 },
    ...solution.steps.map((text, i) => ({ text, step: i + 1 })),
    { text: drawings.length ? '' : solution.diagram || '', step: 0 },
    { text: `∴ ${solution.answer}`, step: -1 },
  ].filter(({ text }) => text.trim())
  if (sections.map((s) => s.text).join('\n').length > 12000) return fail()
  const width = 960,
    em = drawings.length ? 36 : 44,
    pad = 48,
    maxWidth = width - pad * 2,
    marks: Mark[] = [],
    highlights: HighlightBand[] = [],
    answerBoxes: { x: number; y: number; w: number; h: number }[] = [],
    shapes: NotebookDrawing['shapes'] = [],
    frames: { afterStep: number; x: number; y: number; width: number; height: number }[] = []
  let y = 48,
    lines = 0
  const emphasis = (options.emphasis ?? keyConcepts(solution)).slice(0, 4)
  // Preserve every proof step in order. Drawing descriptions are replaced only by their exact geometry.
  sections.forEach(({ text: section, step }, index) => {
    const sectionStart = marks.length
    const sectionLines: { start: number; end: number }[] = []
    for (const line of section.replace(/\r/g, '').split('\n')) {
      const parsed = parseHandwriting(line)
      if (parsed.type !== 'row') return fail()
      const runs: Node[][] = []
      let run: Node[] = []
      for (const node of parsed.children) {
        run.push(node)
        if (isBreak(node)) {
          runs.push(run)
          run = []
        }
      }
      if (run.length) runs.push(run)
      let row: Node[] = []
      function flush() {
        if (!row.length) return
        const b = layout({ type: 'row', children: row }, em, measure)
        y += b.a
        const start = marks.length
        marks.push(
          ...shifted(b, pad, y).map((m) => ({ ...m, answer: index === sections.length - 1 })),
        )
        sectionLines.push({ start, end: marks.length })
        y += b.d + em * 0.55
        row = []
        lines++
      }
      for (const nodes of runs) {
        const fits = (children: Node[]) =>
          layout({ type: 'row', children }, em, measure).w <= maxWidth
        const append = (children: Node[]) => {
          if (!fits(children)) return fail()
          if (!fits([...row, ...children])) flush()
          row.push(...children)
        }
        if (fits(nodes)) append(nodes)
        else {
          for (const term of mathTerms(nodes)) {
            if (fits(term)) append(term)
            else {
              // A long product can have no binary operator; wrap between whole atoms instead.
              for (const atom of mathAtoms(term)) append(atom)
            }
          }
        }
      }
      flush()
    }
    if (step === -1) {
      for (const line of sectionLines) {
        const answer = marks.slice(line.start, line.end).filter((mark) => mark.text !== '∴')
        if (!answer.length) continue
        const left = Math.min(...answer.map((mark) => mark.x))
        const right = Math.max(...answer.map((mark) => mark.x + mark.w))
        const top = Math.min(...answer.map((mark) => mark.y))
        const bottom = Math.max(...answer.map((mark) => mark.y + mark.h))
        const gap = em * 0.16
        answerBoxes.push({
          x: left - gap,
          y: top - gap,
          w: right - left + gap * 2,
          h: bottom - top + gap * 2,
        })
      }
    }
    if (options.highlight !== false) {
      const ranges: { start: number; end: number; text: string }[] = []
      if (step > 0) {
        for (const selected of emphasis.filter((item) => item.step === step)) {
          if (
            typeof selected.text !== 'string' ||
            !selected.text.trim() ||
            selected.text.length > 120
          )
            continue
          // Match whole laid-out glyphs; never guess a cut through a word or fraction.
          let target: string[]
          try {
            target = layout(parseHandwriting(selected.text), em, measure).marks.map((m) => m.text)
          } catch {
            continue
          }
          if (!target.length) continue
          for (let at = sectionStart; at + target.length <= marks.length; at++) {
            if (target.every((text, i) => marks[at + i]!.text === text)) {
              ranges.push({ start: at, end: at + target.length, text: selected.text })
              break
            }
          }
        }
      }
      for (const range of ranges) {
        for (const line of sectionLines) {
          const selected = marks.slice(
            Math.max(range.start, line.start),
            Math.min(range.end, line.end),
          )
          if (!selected.length || range.end <= line.start || range.start >= line.end) continue
          for (const mark of selected) mark.bold = true
          const left = Math.min(...selected.map((m) => m.x))
          const right = Math.max(...selected.map((m) => m.x + m.w))
          const top = Math.min(...selected.map((m) => m.y))
          const bottom = Math.max(...selected.map((m) => m.y + m.h))
          const x = Math.max(8, left - em * 0.13)
          const bandY = top + Math.min((bottom - top) * 0.18, em * 0.14)
          highlights.push({
            x,
            y: bandY,
            w: Math.min(width - 8, right + em * 0.13) - x,
            h: bottom - bandY + em * 0.08,
            step,
            text: range.text,
          })
        }
      }
    }
    y += em * 0.25
    if (step > 0) {
      for (const drawing of drawings.filter((d) => d.afterStep === step)) {
        const panel = planDrawing(drawing, solution.steps.length, measure)
        frames.push({ afterStep: step, x: pad, y, width: maxWidth, height: drawing.height })
        marks.push(...panel.marks.map((mark) => ({ ...mark, x: mark.x + pad, y: mark.y + y })))
        shapes.push(
          ...panel.shapes.map((shape) => ({
            ...shape,
            x1: shape.x1 + pad,
            x2: shape.x2 + pad,
            y1: shape.y1 + y,
            y2: shape.y2 + y,
          })),
        )
        y += drawing.height + em * 0.5
      }
    }
  })
  if (frames.length !== drawings.length) return fail()
  const height = Math.ceil(y + 32)
  if (!marks.length || lines > 100 || width * height * 2.25 > 6_000_000) return fail()
  return {
    width,
    height,
    marks,
    shapes,
    frames,
    highlights,
    answerBoxes,
    usedFallbackFont: false as const,
  }
}

function planDrawing(drawing: NotebookDrawing, steps: number, measure: Measure) {
  const inside = (x: number, y: number) =>
    Number.isFinite(x) &&
    Number.isFinite(y) &&
    x >= 24 &&
    x <= 840 &&
    y >= 24 &&
    y <= drawing.height - 24
  if (
    !Number.isInteger(drawing.afterStep) ||
    drawing.afterStep < 1 ||
    drawing.afterStep > steps ||
    !Number.isInteger(drawing.height) ||
    drawing.height < 120 ||
    drawing.height > 600 ||
    !Array.isArray(drawing.shapes) ||
    !drawing.shapes.length ||
    drawing.shapes.length > 40 ||
    !Array.isArray(drawing.labels) ||
    !drawing.labels.length ||
    drawing.labels.length > 40
  )
    return fail()
  for (const shape of drawing.shapes) {
    if (
      !['ellipse', 'line', 'arrow'].includes(shape.kind) ||
      !inside(shape.x1, shape.y1) ||
      !inside(shape.x2, shape.y2) ||
      (shape.x1 === shape.x2 && shape.y1 === shape.y2) ||
      (shape.kind === 'ellipse' && (shape.x2 - shape.x1 < 32 || shape.y2 - shape.y1 < 32))
    )
      return fail()
  }
  const marks: Mark[] = [],
    rectangles: { x: number; y: number; w: number; h: number }[] = []
  for (const label of drawing.labels) {
    if (
      typeof label.text !== 'string' ||
      !label.text.trim() ||
      label.text.length > 120 ||
      /[\u0000-\u001f]/u.test(label.text) ||
      !inside(label.x, label.y)
    )
      return fail()
    const box = layout(parseHandwriting(label.text), 30, measure)
    if (label.x + box.w > 852 || label.y + box.a + box.d > drawing.height - 8) return fail()
    const rect = { x: label.x, y: label.y, w: box.w, h: box.a + box.d }
    if (
      rectangles.some(
        (other) =>
          rect.x < other.x + other.w + 4 &&
          rect.x + rect.w + 4 > other.x &&
          rect.y < other.y + other.h + 4 &&
          rect.y + rect.h + 4 > other.y,
      )
    )
      return fail()
    rectangles.push(rect)
    marks.push(...shifted(box, label.x, label.y + box.a))
  }
  return { marks, shapes: drawing.shapes }
}

let loaded: Promise<Record<string, HTMLImageElement>> | undefined
function images() {
  // New crops must use the same ink preparation as the rest of the atlas.
  if (Object.values(glyphs).some((glyph) => glyph.inkVersion !== 1))
    return Promise.reject(new Error('unprepared-handwriting'))
  loaded ??= Promise.all(
    Object.entries(glyphs).map(async ([key, glyph]) => {
      const image = new Image()
      image.src = glyph.src
      await new Promise<void>((resolve, reject) => {
        image.onload = () => resolve()
        image.onerror = () => reject(new Error('glyph-unavailable'))
        if (image.complete && image.naturalWidth) resolve()
      })
      return [key, image] as const
    }),
  )
    .then(Object.fromEntries)
    .catch((error) => {
      loaded = undefined
      throw error
    })
  return loaded
}
export type HandwritingResult =
  | { ok: true; blob: Blob; usedFallbackFont: false }
  | { ok: false; missingGlyphs?: string[] }
export async function composeNotebookSolution(
  solution: NotebookSolution,
  options: HandwritingOptions = {},
): Promise<HandwritingResult> {
  try {
    const missing = missingHandwriting(solution)
    if (missing.length) return { ok: false, missingGlyphs: missing }
    const canvas = document.createElement('canvas'),
      ctx = canvas.getContext('2d')
    if (!ctx) return { ok: false }
    const plan = planHandwriting(solution, undefined, options)
    const source = await images()
    canvas.width = Math.ceil(plan.width * 1.5)
    canvas.height = Math.ceil(plan.height * 1.5)
    ctx.scale(1.5, 1.5)
    ctx.fillStyle = '#fff'
    ctx.fillRect(0, 0, plan.width, plan.height)
    // Paint translucent marker ink behind all handwriting and fixed math geometry.
    ctx.fillStyle = 'rgba(255, 229, 70, 0.52)'
    for (const band of plan.highlights) ctx.fillRect(band.x, band.y, band.w, band.h)
    ctx.strokeStyle = '#10161e'
    ctx.lineWidth = 1.8
    ctx.lineCap = 'round'
    ctx.lineJoin = 'round'
    for (const shape of plan.shapes) {
      ctx.beginPath()
      if (shape.kind === 'ellipse') {
        ctx.ellipse(
          (shape.x1 + shape.x2) / 2,
          (shape.y1 + shape.y2) / 2,
          (shape.x2 - shape.x1) / 2,
          (shape.y2 - shape.y1) / 2,
          0,
          0,
          Math.PI * 2,
        )
      } else {
        ctx.moveTo(shape.x1, shape.y1)
        ctx.lineTo(shape.x2, shape.y2)
        if (shape.kind === 'arrow') {
          const angle = Math.atan2(shape.y2 - shape.y1, shape.x2 - shape.x1)
          for (const offset of [-0.45, 0.45]) {
            ctx.moveTo(shape.x2, shape.y2)
            ctx.lineTo(
              shape.x2 - 12 * Math.cos(angle + offset),
              shape.y2 - 12 * Math.sin(angle + offset),
            )
          }
        }
      }
      ctx.stroke()
    }
    for (const mark of plan.marks) {
      ctx.fillStyle = mark.answer ? '#c7353d' : '#10161e'
      const inkWeight = mark.bold ? 1.35 : 1
      if (mark.text === 'bar') {
        const h = mark.em * 0.0444 * inkWeight
        ctx.fillRect(mark.x, mark.y + (mark.h - h) / 2, mark.w, h)
        continue
      }
      const vector = !glyphs[mark.text] ? mathStrokes[mark.text] : undefined
      if (vector) {
        ctx.strokeStyle = ctx.fillStyle
        ctx.lineWidth = Math.max(0.8, mark.em * 0.0444) * inkWeight
        for (const stroke of vector.strokes) {
          ctx.beginPath()
          stroke.forEach(([x, y], i) => {
            const px = mark.x + (x! / 100) * mark.w,
              py = mark.y + (y! / 100) * mark.h
            if (i === 0) ctx.moveTo(px, py)
            else ctx.lineTo(px, py)
          })
          ctx.stroke()
        }
        continue
      }
      const glyph = glyphs[mark.text]!,
        im = source[mark.text]!,
        px = mark.w * glyph.padX,
        py = mark.h * glyph.padY
      const x = mark.x - px,
        y = mark.y - py,
        w = mark.w + px * 2,
        h = mark.h + py * 2
      if (mark.answer || mark.bold) {
        const layer = document.createElement('canvas')
        layer.width = Math.ceil(w * 1.5) + 2
        layer.height = Math.ceil(h * 1.5) + 2
        const lc = layer.getContext('2d')
        if (!lc) return { ok: false }
        lc.drawImage(im, 0, 0, w * 1.5, h * 1.5)
        // Thicken the teacher's own ink around its original position, never stretch
        // the glyph or substitute a font. Existing transparent padding keeps it inside.
        if (mark.bold) {
          const radius = ((mark.em * 0.0444 * (inkWeight - 1)) / 2) * 1.5
          for (let i = 0; i < 8; i++) {
            const angle = (i * Math.PI) / 4
            lc.drawImage(im, Math.cos(angle) * radius, Math.sin(angle) * radius, w * 1.5, h * 1.5)
          }
        }
        lc.globalCompositeOperation = 'source-in'
        lc.fillStyle = mark.answer ? '#c7353d' : '#10161e'
        lc.fillRect(0, 0, layer.width, layer.height)
        ctx.drawImage(layer, x, y, layer.width / 1.5, layer.height / 1.5)
      } else ctx.drawImage(im, x, y, w, h)
    }
    ctx.strokeStyle = '#c7353d'
    ctx.lineWidth = 1.8
    for (const box of plan.answerBoxes) ctx.strokeRect(box.x, box.y, box.w, box.h)
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png'))
    if (!blob || blob.type !== 'image/png') return { ok: false }
    return { ok: true, blob, usedFallbackFont: plan.usedFallbackFont }
  } catch (error) {
    if (error instanceof MissingHandwritingError)
      return { ok: false, missingGlyphs: error.missingGlyphs }
    return { ok: false }
  }
}
