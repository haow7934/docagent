/**
 * @description 全局通用常量类
 */

// 注册页的密码强度提示
export const REGEX = {
  HAS_UPPER: /[A-Z]/,        // An uppercase letter
  HAS_LOWER: /[a-z]/,        // A lowercase letter
  HAS_NUMBER: /\d/,          // 包含数字
  HAS_SPECIAL: /[@$!%*?&]/   // 包含特殊符号
}

// 浏览器缓存 Key 常量
export const STORAGE_KEYS = {
  ACCESS_TOKEN: 'accessToken',
  REFRESH_TOKEN: 'refreshToken',
  // 当前 Agent 会话。侧栏和全局助理都要读写它，写成字面量迟早会写岔。
  GLOBAL_SESSION: 'global_session_id'
}

// 默认模型。两个对话入口各自硬编码过一份，改一处漏一处，提到这里。
export const DEFAULT_MODEL = 'deepseek-flash'
