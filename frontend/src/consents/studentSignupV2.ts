import { STUDENT_RETENTION } from './studentRetention'

export const STUDENT_SIGNUP_CONSENT = {
  version: 'student-v2',
  title: '학생 회원가입 및 개인정보 수집·이용 동의',
  intro: '학생 본인 계정으로 서비스를 이용하기 위해 아래 내용을 확인해 주세요.',
  sections: [
    {
      heading: '수집·이용하는 정보',
      rows: [
        { label: '학생 정보', value: '이름, 학년, 학교, 소속 학원·반, 학생 연락처(등록된 경우)' },
        { label: '계정 정보', value: '학생 ID, PIN 인증 정보, 카카오 서비스 사용자 식별자(연결한 경우), 접속 기록' },
        { label: '학습 정보', value: '출결, 수업, 숙제, 시험 결과, 학습 피드백' },
      ],
    },
    {
      heading: '이용 목적과 보유 기간',
      rows: [
        { label: '이용 목적', value: `학생 본인 확인, 로그인, ${STUDENT_RETENTION.purpose}` },
        { label: '보유 기간', value: STUDENT_RETENTION.period },
        { label: '퇴원 기준', value: STUDENT_RETENTION.withdrawal },
      ],
    },
    {
      heading: '동의 거부 및 철회',
      rows: [
        { label: '동의 거부', value: '동의를 거부할 수 있으나 계정 가입과 서비스 이용이 제한됩니다.' },
        { label: '철회·삭제', value: STUDENT_RETENTION.deletion },
      ],
    },
  ],
}
