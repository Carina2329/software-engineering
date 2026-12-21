<script setup lang="ts">
/**
 * 登录/注册/找回密码共用布局组件，负责品牌区、标题、副标题和表单插槽的统一展示。
 */
defineProps<{
  title: string
  subtitle: string
  eyebrow?: string
}>()
</script>

<template>
  <main class="auth-layout">
    <section class="auth-story" aria-label="平台介绍">
      <div class="brand">
        <span class="brand-mark">竞</span>
        <span>
          <strong>Campus Contest</strong>
          <small>学科竞赛协作平台</small>
        </span>
      </div>

      <div class="story-copy">
        <p class="story-kicker">学科竞赛协作平台</p>
        <h1>从报名到评审，<br />都在这里完成。</h1>
        <p class="story-lead">
          学生可以查找赛事、组队报名并提交作品；<br />
          教师和管理员可以处理报名确认、评审与管理事务。
        </p>
      </div>

      <div class="trust-points">
        <div>
          <span>01</span>
          <p><strong>查找赛事</strong>查看开放中的竞赛、届次和报名时间</p>
        </div>
        <div>
          <span>02</span>
          <p><strong>报名与作品</strong>完成组队报名、材料上传与作品提交</p>
        </div>
        <div>
          <span>03</span>
          <p><strong>评审与管理</strong>教师、评委和管理员按职责处理</p>
        </div>
      </div>
    </section>

    <section class="auth-panel">
      <div class="panel-card">
        <p class="eyebrow">{{ eyebrow || '账号服务' }}</p>
        <h2>{{ title }}</h2>
        <p class="subtitle">{{ subtitle }}</p>
        <slot />
      </div>
      <p class="panel-footnote">Campus Contest · 学科竞赛协作平台</p>
    </section>
  </main>
</template>

<style scoped>
.auth-layout {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(430px, 0.95fr);
  min-height: 100vh;
}

.auth-story {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  overflow: hidden;
  padding: clamp(32px, 5vw, 72px);
  color: #f4f5eb;
  background:
    linear-gradient(145deg, rgba(10, 35, 31, 0.96), rgba(10, 31, 28, 0.9)),
    repeating-linear-gradient(
      125deg,
      transparent 0,
      transparent 38px,
      rgba(255, 255, 255, 0.035) 39px,
      transparent 40px
    );
}

.auth-story::before {
  position: absolute;
  right: -18%;
  bottom: 8%;
  width: 55%;
  aspect-ratio: 1;
  border: 1px solid rgba(214, 178, 94, 0.28);
  border-radius: 50%;
  box-shadow:
    0 0 0 70px rgba(214, 178, 94, 0.035),
    0 0 0 140px rgba(214, 178, 94, 0.025);
  content: "";
}

.brand {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: 14px;
}

.brand-mark {
  display: grid;
  width: 46px;
  height: 46px;
  place-items: center;
  border: 1px solid rgba(255, 255, 255, 0.28);
  border-radius: 12px 12px 12px 3px;
  color: #102923;
  background: #d8ba70;
  font-family: Georgia, "Songti SC", serif;
  font-size: 25px;
  font-weight: 700;
}

.brand strong,
.brand small {
  display: block;
}

.brand strong {
  font-family: Georgia, "Songti SC", serif;
  font-size: 18px;
  letter-spacing: 0.04em;
}

.brand small {
  margin-top: 3px;
  color: rgba(244, 245, 235, 0.62);
  font-size: 12px;
  letter-spacing: 0.14em;
}

.story-copy {
  position: relative;
  z-index: 1;
  max-width: 650px;
  margin: min(10vh, 110px) 0;
}

.story-kicker,
.eyebrow {
  margin: 0 0 18px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.18em;
  text-transform: uppercase;
}

.story-kicker {
  color: #d8ba70;
}

.story-copy h1 {
  margin: 0;
  font-family: Georgia, "Songti SC", serif;
  font-size: clamp(38px, 5vw, 72px);
  font-weight: 500;
  line-height: 1.13;
  letter-spacing: -0.04em;
}

.story-lead {
  max-width: 520px;
  margin: 28px 0 0;
  color: rgba(244, 245, 235, 0.66);
  font-size: 15px;
  line-height: 1.9;
}

.trust-points {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  border-top: 1px solid rgba(255, 255, 255, 0.13);
}

.trust-points div {
  padding: 20px 18px 0 0;
}

.trust-points div + div {
  padding-left: 18px;
  border-left: 1px solid rgba(255, 255, 255, 0.13);
}

.trust-points span {
  color: #d8ba70;
  font-family: Georgia, serif;
  font-size: 13px;
}

.trust-points p {
  margin: 8px 0 0;
  color: rgba(244, 245, 235, 0.58);
  font-size: 12px;
  line-height: 1.65;
}

.trust-points strong {
  display: block;
  color: #f4f5eb;
  font-size: 13px;
  font-weight: 600;
}

.auth-panel {
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: clamp(26px, 5vw, 76px);
  background:
    radial-gradient(circle at 95% 3%, rgba(216, 186, 112, 0.18), transparent 19rem),
    #f7f8f3;
}

.panel-card {
  width: 100%;
  max-width: 480px;
  margin: 0 auto;
  padding: clamp(24px, 4vw, 46px);
  border: 1px solid rgba(18, 50, 43, 0.1);
  border-radius: 18px 18px 18px 4px;
  background: rgba(255, 255, 255, 0.84);
  box-shadow: 0 24px 70px rgba(19, 47, 41, 0.09);
  backdrop-filter: blur(12px);
}

.eyebrow {
  color: #6d7f77;
}

.panel-card h2 {
  margin: 0;
  color: #132d27;
  font-family: Georgia, "Songti SC", serif;
  font-size: clamp(29px, 3vw, 38px);
  font-weight: 500;
  letter-spacing: -0.03em;
}

.subtitle {
  margin: 12px 0 28px;
  color: #6a7873;
  font-size: 14px;
  line-height: 1.7;
}

.panel-footnote {
  margin: 20px auto 0;
  color: #8a9691;
  font-size: 11px;
  letter-spacing: 0.12em;
}

@media (max-width: 980px) {
  .auth-layout {
    grid-template-columns: 1fr;
  }

  .auth-story {
    min-height: 290px;
    padding: 28px;
  }

  .story-copy {
    margin: 44px 0 0;
  }

  .story-copy h1 {
    font-size: clamp(32px, 8vw, 52px);
  }

  .story-lead,
  .trust-points {
    display: none;
  }

  .auth-panel {
    min-height: calc(100vh - 290px);
    padding: 32px 18px;
  }
}

@media (max-width: 560px) {
  .auth-story {
    min-height: 220px;
  }

  .story-copy {
    margin-top: 32px;
  }

  .story-copy h1 {
    font-size: 34px;
  }

  .story-kicker {
    margin-bottom: 10px;
  }

  .auth-panel {
    min-height: auto;
    padding: 20px 12px 32px;
  }

  .panel-card {
    padding: 24px 18px;
    border-radius: 14px 14px 14px 4px;
  }
}
</style>
