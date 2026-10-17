import { GUARDIAN_RETENTION } from './guardianRetention'

// 아직 보호자 가입·동의가 없는 최초 발행 전 문서다. 발행 후에는 버전과 본문을 함께 보존한다.
export const GUARDIAN_SIGNUP_CONSENT = {
  version: 'guardian-v1',
  title: '보호자 계정 개인정보 수집·이용 동의',
  sections: [
    {
      heading: '수집·이용하는 정보',
      rows: [
        { label: '계정 정보', value: '카카오 서비스 사용자 식별자, 로그인 및 접속 기록' },
        { label: '연결 정보', value: '학생과의 보호자 연결 관계, 연결 확인 시각과 방법' },
      ],
    },
    {
      heading: '이용 목적과 보유 기간',
      rows: [
        { label: '이용 목적', value: GUARDIAN_RETENTION.purpose },
        { label: '보유 기간', value: GUARDIAN_RETENTION.period },
        { label: '연결 해제', value: GUARDIAN_RETENTION.unlink },
        { label: '보유 범위', value: GUARDIAN_RETENTION.scope },
      ],
    },
    {
      heading: '권리 안내',
      rows: [
        { label: '동의 거부', value: '동의를 거부할 수 있으나 보호자 계정 가입과 학생 정보 열람이 제한됩니다.' },
        { label: '탈퇴·삭제', value: GUARDIAN_RETENTION.deletion },
        { label: '열람 범위', value: '현재 보호자 계정은 연결된 학생의 학습 정보를 읽기 전용으로만 열람할 수 있습니다.' },
      ],
    },
  ],
}
