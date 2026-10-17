import type { ConsentDocument } from './v1'
import { STUDENT_RETENTION } from './studentRetention'

export const CONSENT_V2: ConsentDocument = {
  version: 'v2',
  title: '개인정보 수집·이용 동의서',
  intro: '본 학원은 학생 관리 및 학부모 안내를 위해 아래와 같이 개인정보를 수집·이용합니다. 내용을 확인하시고 동의 여부를 결정해 주세요.',
  sections: [
    {
      heading: '1. 학생 정보',
      rows: [
        { label: '수집 항목', value: '이름, 학년, 학교, 학생 연락처(선택), 소속 학원·반, 출결·숙제·시험 결과·학습 피드백' },
        { label: '이용 목적', value: `학생 본인 식별, ${STUDENT_RETENTION.purpose}` },
        { label: '보유 기간', value: STUDENT_RETENTION.period },
        { label: '퇴원 기준', value: STUDENT_RETENTION.withdrawal },
      ],
    },
    {
      heading: '2. 보호자 정보',
      rows: [
        { label: '수집 항목', value: '보호자 성명, 보호자 연락처' },
        { label: '이용 목적', value: '학생 상태 및 학습 피드백 안내, 비상 시 연락' },
        { label: '보유 기간', value: STUDENT_RETENTION.period },
      ],
    },
    {
      heading: '3. 동의 거부 및 철회',
      rows: [
        { label: '동의 거부', value: '동의를 거부할 권리가 있으며, 거부 시 학원 등록·이용이 제한될 수 있습니다.' },
        { label: '철회·삭제', value: STUDENT_RETENTION.deletion },
      ],
    },
  ],
  acknowledgementLabel: '위 내용을 모두 확인하였으며, 학생 및 보호자 개인정보의 수집·이용에 동의합니다.',
}
