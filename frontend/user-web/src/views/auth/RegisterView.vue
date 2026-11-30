<script setup lang="ts">
/*
 * Registration in two steps: verify the mailbox, then create the account with the
 * returned verification id. The code sent to the mailbox is never displayed by
 * the application; the development fixture accepts any six characters.
 */
import PasswordInput from "../../../../shared/PasswordInput.vue";
import AuthLayout from "../../../../shared/AuthLayout.vue";
import UiIcon from "../../../../shared/UiIcon.vue";
import { computed, onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { register, requestEmailVerification } from "../../api/account";
import type { EmailVerificationTicket } from "../../api/contracts";
import { newIdempotencyKey } from "../../app/keys";
import { problemMessage } from "../../app/problems";
import { ensureEntryContext, entryLimits, passwordRuleText } from "../../app/entry";

const router = useRouter();

const email = ref("");
const displayName = ref("");
const password = ref("");
const passwordConfirmation = ref("");
const confirmationChecked = ref(false);
const passwordsDiffer = computed(
  () => confirmationChecked.value && passwordConfirmation.value !== password.value,
);
const code = ref("");
const ticket = ref<EmailVerificationTicket | null>(null);
const sending = ref(false);
const submitting = ref(false);
const error = ref<string | null>(null);
const notice = ref<string | null>(null);

const canSendCode = computed(() => !sending.value && email.value.trim().length > 3);
const canSubmit = computed(
  () =>
    !submitting.value &&
    ticket.value !== null &&
    code.value.trim().length > 0 &&
    password.value.length > 0 &&
    passwordConfirmation.value.length > 0 &&
    displayName.value.trim().length > 0,
);

onMounted(() => {
  void ensureEntryContext();
});

async function sendCode(): Promise<void> {
  if (!canSendCode.value) return;
  error.value = null;
  notice.value = null;
  sending.value = true;
  try {
    const accepted = await requestEmailVerification(
      { purpose: "registration", email: email.value.trim() },
      newIdempotencyKey(),
    );
    ticket.value = accepted.requests[0] ?? null;
    notice.value = "验证码申请已受理，邮件正在发送，请在有效期内填写。";
  } catch (caught) {
    error.value = problemMessage(caught);
  } finally {
    sending.value = false;
  }
}

async function submit(): Promise<void> {
  if (!canSubmit.value || !ticket.value) return;
  error.value = null;
  confirmationChecked.value = true;
  if (passwordsDiffer.value) return;
  submitting.value = true;
  try {
    const created = await register(
      {
        email: email.value.trim(),
        display_name: displayName.value.trim(),
        password: password.value,
        verification_id: ticket.value.verification_id,
        code: code.value.trim(),
      },
      newIdempotencyKey(),
    );
    await router.replace({
      name: "login",
      state: { registrationEmail: created.email },
    });
  } catch (caught) {
    error.value = problemMessage(caught);
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <AuthLayout
    flat
    brand="校园二手交易"
    intro-title="开通校园交易账号"
    intro-description="注册后可以收藏商品，也可以发布自己的闲置。"
    :intro-features="[
      { title: '收取验证码', description: '收不到邮件时，核对邮箱地址并检查垃圾邮件。' },
      { title: '填写昵称', description: '其他同学可以在商品页面看到你的昵称。' },
      { title: '发布闲置', description: '注册后填写商品信息，在「我的商品」查看审核结果。' },
    ]"
    title="注册"
    description="先验证邮箱，再用验证码创建账户。"
  >
    <form class="auth-form" @submit.prevent="submit">
      <div class="field">
        <label class="field__label" for="reg-email">邮箱</label>
        <div class="auth__verification">
          <input
            id="reg-email"
            placeholder="请输入邮箱地址"
            v-model="email"
            class="input"
            type="email"
            autocomplete="email"
            required
          />
          <button type="button" class="btn" :disabled="!canSendCode" @click="sendCode">
            <UiIcon name="mail" />
            {{ sending ? "发送中…" : ticket ? "重新发送" : "获取验证码" }}
          </button>
        </div>
      </div>

      <div class="field">
        <label class="field__label" for="reg-code">邮箱验证码</label>
        <input
          id="reg-code"
          placeholder="请输入邮箱验证码"
          v-model="code"
          class="input"
          inputmode="numeric"
          autocomplete="one-time-code"
          :maxlength="entryLimits?.email_code_length ?? 6"
          required
        />
        <span class="field__hint">
          {{ entryLimits ? `${entryLimits.email_code_length} 位，` : "" }}有效期
          {{ entryLimits ? Math.round(entryLimits.code_ttl_seconds / 60) : 10 }} 分钟
        </span>
      </div>

      <div class="field">
        <label class="field__label" for="reg-name">昵称</label>
        <input
          id="reg-name"
          placeholder="请输入昵称"
          v-model="displayName"
          class="input"
          :maxlength="entryLimits?.display_name_max_length ?? 24"
          required
        />
      </div>

      <div class="field">
        <label class="field__label" for="reg-password">密码</label>
        <PasswordInput
          id="reg-password"
          placeholder="请设置密码"
          v-model="password"
          visibility-label="显示密码"
          autocomplete="new-password"
          :minlength="entryLimits?.password_min_length ?? 10"
          :maxlength="entryLimits?.password_max_length ?? 128"
          required
        />
        <span class="field__hint">{{ passwordRuleText(entryLimits) }}</span>
      </div>

      <div class="field">
        <label class="field__label" for="reg-password-confirmation">确认密码</label>
        <PasswordInput
          id="reg-password-confirmation"
          v-model="passwordConfirmation"
          placeholder="请再次输入密码"
          visibility-label="显示确认密码"
          autocomplete="new-password"
          :maxlength="entryLimits?.password_max_length ?? 128"
          :aria-invalid="passwordsDiffer || undefined"
          :aria-describedby="passwordsDiffer ? 'reg-password-confirmation-error' : undefined"
          required
        />
        <p
          v-if="passwordsDiffer"
          id="reg-password-confirmation-error"
          class="field__error"
          role="alert"
        >
          两次输入的密码不一致。
        </p>
      </div>

      <p v-if="notice" class="banner banner--info">{{ notice }}</p>
      <p v-if="error" class="field__error" role="alert">{{ error }}</p>

      <button class="btn btn--primary btn--block" type="submit" :disabled="!canSubmit">
        <UiIcon name="check" />
        {{ submitting ? "正在创建账户…" : "创建账户" }}
      </button>
    </form>

    <template #footer>
      <p>已有账户？ <RouterLink to="/login">登录</RouterLink></p>
    </template>
  </AuthLayout>
</template>

<style scoped>
.auth__verification {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: var(--space-2);
}
</style>
