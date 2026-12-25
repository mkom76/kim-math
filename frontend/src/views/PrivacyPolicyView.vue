<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowLeft } from '@element-plus/icons-vue'
import { STUDENT_RETENTION } from '@/consents/studentRetention'
import { GUARDIAN_RETENTION } from '@/consents/guardianRetention'

const router = useRouter()
const contactEmail = (import.meta.env.VITE_PRIVACY_CONTACT_EMAIL || '').trim()
const contactLabel = computed(
  () => contactEmail || '소속 학원 관리자 또는 Play 스토어에 표시된 개발자 연락처',
)
</script>

<template>
  <main class="privacy-page">
    <article class="privacy-card">
      <header class="privacy-header">
        <el-button :icon="ArrowLeft" text @click="router.back()">뒤로</el-button>
        <div>
          <p class="eyebrow">김수학 학생</p>
          <h1>개인정보처리방침</h1>
          <p class="effective-date">최종 개정: 2026년 12월 5일</p>
        </div>
      </header>

      <p>
        김수학 및 서비스를 이용하는 소속 학원(이하 “운영자”)은 학생의 학습 관리와 학부모 안내에
        필요한 범위에서 개인정보를 처리합니다. 운영자는 관련 법령을 준수하며, 아래 목적 이외의
        용도로 개인정보를 이용하지 않습니다.
      </p>

      <section>
        <h2>1. 처리하는 개인정보</h2>
        <ul>
          <li>학생 정보: 이름, 학년, 학교, 학생 연락처(선택), 소속 학원·반</li>
          <li>보호자 이름과 연락처, 대표 보호자 지정 및 문자 수신 설정</li>
          <li>교사의 솔라피 계정 식별자, 암호화된 API Key와 Secret, 발신번호, 직접 입력한 수신번호와 문자 발송 기록</li>
          <li>보호자 연결 정보: 학생과의 연결 관계, 연결 확인 시각과 방법</li>
          <li>계정·보안 정보: 학생 ID, 암호화된 PIN, 카카오 서비스 사용자 식별자, 로그인 기록, 세션 정보</li>
          <li>
            손글씨 풀이: 사용자가 선택해 전송한 문제 사진, 판독한 문제, 생성한 해설, 이용 횟수
          </li>
          <li>학습 정보: 시험 답안·점수·오답, 숙제, 출결, 수업 피드백, 영상 학습 진도</li>
          <li>
            앱 정보: 앱 플랫폼 및 버전, YouTube 영상 재생 시 기기 무결성 증명 정보, 푸시 기능 활성화
            시 알림용 기기 토큰
          </li>
        </ul>
      </section>

      <section>
        <h2>2. 이용 목적</h2>
        <ul>
          <li>학생 본인 확인과 로그인 상태 유지</li>
          <li>수업, 시험, 숙제, 출결, 클리닉 및 학습 진도 관리</li>
          <li>학생·보호자에게 학습 피드백과 알림 제공</li>
          <li>과거 학습 이력 조회 및 재수강 시 학습 연속성 유지</li>
          <li>{{ GUARDIAN_RETENTION.purpose }}</li>
          <li>사용자가 요청한 문제의 판독과 손글씨 해설 생성</li>
          <li>서비스 보안, 장애 대응 및 부정 이용 방지</li>
        </ul>
      </section>

      <section>
        <h2>3. 보유 기간</h2>
        <p>
          손글씨 풀이의 사진·문제·결과는 앱 서버에서 요청 후 최대 약 10분 임시 보관하고 삭제하며
          별도 학습 기록으로 저장하지 않습니다. 취소·화면 종료 시 삭제를 요청합니다. 이용 한도
          적용을 위한 계정 식별값은 서버 비밀값으로 해시 처리합니다. 계정별 일별 횟수는 최대 35일,
          전체 월별 횟수는 이번 달과 지난달까지 보관하고 다음 이용 요청 시 정리합니다. 외부 서비스의
          보유 기간은 아래 안내를 확인해주세요.
        </p>
        <p>
          학생 기본정보와 계정 정보, 학생 명부에 등록된 학생·보호자 연락처, 학생별 문자 내역, 학습 기록과
          관련 동의 증빙은 {{ STUDENT_RETENTION.period }} 동안 보관합니다. 퇴원 후에는 과거 학습
          이력 조회와 재수강 시 학습 연속성 유지를 위해 필요한 범위에서만 이용합니다.
          보유 기간이 끝나거나 처리 목적이 달성되면 지체 없이 안전하게 삭제합니다.
        </p>
        <p>{{ STUDENT_RETENTION.withdrawal }}</p>
        <p>보호자 로그인 계정의 보유 기준은 다음과 같습니다: {{ GUARDIAN_RETENTION.period }}.</p>
        <p>{{ GUARDIAN_RETENTION.unlink }}</p>
        <p>{{ GUARDIAN_RETENTION.scope }}</p>
        <p>{{ GUARDIAN_RETENTION.deletion }}</p>
        <p>
          세션·자동 로그인 토큰 등 임시 인증 정보에는 학생·보호자 계정의
          3년 보유 기간을 적용하지 않고 각 유효기간과 로그아웃·철회 기준을 적용합니다.
        </p>
        <p>
          {{ STUDENT_RETENTION.deletion }} 법령상 별도 보존 의무가 있는 정보는 해당
          법정 기간까지만 다른 정보와 분리하여 보관합니다. 현재 서비스에는 결제·정산
          기능이 없으며, 회계 자료를 이유로 모든 개인정보를 5년 보관하지 않습니다.
        </p>
      </section>

      <section>
        <h2>4. 외부 서비스 이용</h2>
        <p>
          교사 또는 조교가 실제 문자 발송을 요청하면 문자 전송과 결과 확인을 위해 솔라피에
          발신번호와 수신번호, 문자 내용을 전달합니다. 학생을 선택하면 문자 수신을 허용한 대표 보호자의 번호를,
          직접 입력 권한이 있는 교사가 번호를 입력하면 해당 번호를 사용합니다.
        </p>
        <p>
          손글씨 풀이에서 사진을 선택하는 것만으로는 전송하지 않습니다. 전송 안내 확인 후 풀이
          받기를 누르면 문제 사진과 판독한 문제·풀이 텍스트를 OpenAI API에 전송합니다. 계정 ID·소속
          학원·반·연락처를 별도 항목으로 전송하지 않지만 사진 안의 이름이나 얼굴은 포함될 수
          있으므로 촬영 전에 제외해주세요. 해당 자료는 문제 판독·풀이 작성·수학 검증에 사용됩니다.
          운영 설정에 따라 손글씨 이미지를 이용자 기기에서 조합하거나, 검증된 풀이와 교사의 필체
          참고 자료를 OpenAI API에 전송해 생성합니다. 이미지 생성 방식에서는 생성된 해설 이미지도
          OpenAI API에 전송해 수식과 정답이 검증된 풀이와 일치하는지 확인합니다. OpenAI는 API 자료를
          기본적으로 모델 훈련에 사용하지 않으며, 악용 감시
          기록은 통상 최대 30일 보관될 수 있습니다.
          <a
            href="https://developers.openai.com/api/docs/guides/your-data"
            target="_blank"
            rel="noopener noreferrer"
            >OpenAI API 데이터 처리 안내</a
          >
        </p>
        <ul>
          <li>
            OpenAI: 교사가 AI 피드백 생성을 요청한 경우 학생 이름, 시험·숙제 결과와 교사 피드백
            일부가 피드백 문안 생성을 위해 전송될 수 있습니다.
          </li>
          <li>
            Google Firebase Cloud Messaging: 푸시 알림 기능이 활성화된 버전에서는 알림 전달을 위해
            기기 토큰과 알림 전송 정보가 처리될 수 있습니다.
          </li>
          <li>
            YouTube: 교사가 등록한 해설 영상을 재생할 때 YouTube의 개인정보처리방침이 적용될 수
            있습니다.
          </li>
          <li>
            카카오: 카카오 로그인을 선택한 경우 본인 인증과 계정 연결을 위해 카카오
            인증 서비스를 이용합니다. 서비스는 카카오 액세스·리프레시 토큰을 보관하지
            않고 서비스 사용자 식별자만 계정 연결에 사용합니다.
          </li>
        </ul>
        <p>
          운영자는 위 서비스를 개인정보 처리 목적에 필요한 범위에서만 사용하며, 서비스 제공자의
          보안·개인정보 보호 조건을 확인합니다.
        </p>
      </section>

      <section>
        <h2>5. 아동·청소년의 개인정보</h2>
        <p>
          카카오 학생 회원가입은 만 15세 이상 학생을 대상으로 하며, 학생이 학원에서
          발급받은 학생 ID와 PIN으로 본인 확인 후 개인정보 수집·이용에 직접 동의합니다.
          대상 연령 미만인 경우 이 가입 경로를 이용할 수 없으며, 필요한 보호자 동의
          절차를 거쳐야 합니다. 학생과 보호자는 학원에 정보의 열람, 정정, 동의 철회
          또는 삭제를 요청할 수 있습니다.
        </p>
      </section>

      <section>
        <h2>6. 이용자의 권리와 삭제 요청</h2>
        <p>
          학생 또는 보호자는 소속 학원 관리자에게 개인정보 열람·정정·삭제 및 처리
          정지를 요청할 수 있습니다. 카카오 가입 학생은 카카오 계정 연결 해제와 서비스
          계정 삭제도 함께 요청할 수 있습니다.
          요청자의 신원을 확인한 뒤 학생·보호자 기본정보, 계정·세션 정보, 시험·숙제·출결·
          피드백·영상 진도 등 학습 기록을 삭제합니다. 동의 증빙도 삭제 검토 대상이며,
          법령상 보존 의무가 있는 기록에 한해서만 해당 법정 기간 동안 분리 보관합니다.
        </p>
      </section>

      <section>
        <h2>7. 안전성 확보 조치</h2>
        <p>
          운영자는 HTTPS 암호화 통신, PIN 단방향 암호화, 역할 기반 접근 제어, 로그인 잠금, 학원별
          데이터 분리와 서버 접근 제한 등 개인정보 보호 조치를 적용합니다.
        </p>
      </section>

      <section>
        <h2>8. 문의</h2>
        <p>
          개인정보 관련 문의나 삭제 요청은
          <a v-if="contactEmail" :href="`mailto:${contactEmail}`">{{ contactLabel }}</a>
          <strong v-else>{{ contactLabel }}</strong>
          로 보내 주세요.
        </p>
      </section>

      <section>
        <h2>9. 방침 변경</h2>
        <p>본 방침이 변경되는 경우 시행 전에 서비스 화면 또는 적절한 방법으로 안내합니다.</p>
      </section>
    </article>
  </main>
</template>

<style scoped>
.privacy-page {
  min-height: 100dvh;
  padding: 24px 16px 48px;
  background: #f5f7fa;
  color: #303133;
}

.privacy-card {
  max-width: 840px;
  margin: 0 auto;
  padding: 32px;
  border: 1px solid #e4e7ed;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 10px 30px rgb(31 45 61 / 8%);
  line-height: 1.75;
}

.privacy-header {
  display: grid;
  gap: 16px;
  margin-bottom: 28px;
}

.privacy-header .el-button {
  width: fit-content;
  padding-left: 0;
}

.eyebrow {
  margin: 0 0 4px;
  color: #2f80ed;
  font-size: 14px;
  font-weight: 700;
}

h1 {
  margin: 0;
  font-size: clamp(28px, 6vw, 40px);
  line-height: 1.2;
}

.effective-date {
  margin: 8px 0 0;
  color: #909399;
  font-size: 14px;
}

section {
  margin-top: 28px;
}

h2 {
  margin-bottom: 8px;
  font-size: 19px;
}

p,
ul {
  margin: 0;
}

ul {
  padding-left: 22px;
}

li + li {
  margin-top: 5px;
}

a {
  color: #2f80ed;
  font-weight: 600;
}

@media (max-width: 600px) {
  .privacy-card {
    padding: 22px 18px;
    border-radius: 12px;
  }
}
</style>
