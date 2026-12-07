module.exports = {
  root: true,
  env: {
    node: true,
    browser: true,
    es2021: true
  },
  extends: [
    'plugin:vue/essential',
    'eslint:recommended'
  ],
  parserOptions: {
    parser: '@babel/eslint-parser',
    ecmaVersion: 2021,
    sourceType: 'module',
    requireConfigFile: false
  },
  rules: {
    // 调试输出：只允许有诊断价值的 warn / error
    'no-console': ['warn', { allow: ['warn', 'error'] }],
    'no-debugger': 'error',
    // 项目里有一批单词组件名（Home、Layout、Register、User、Notice），不强制改
    'vue/multi-word-component-names': 'off',
    // 存量未使用的变量先降为警告，逐步清理
    'no-unused-vars': 'warn',
    'no-empty': 'warn'
  }
}
