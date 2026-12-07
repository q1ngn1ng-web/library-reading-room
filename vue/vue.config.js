const { defineConfig } = require('@vue/cli-service')
module.exports = defineConfig({
  transpileDependencies: true,
  chainWebpack: config => {
    // 内存紧张的机器上关掉并行压缩：terser 会按 CPU 核数起多个 worker 进程，
    // 峰值内存会把整机可用内存压到 earlyoom 的阈值以下，连带把线上后端杀掉。
    // 用法：BUILD_PARALLEL=false npm run build
    if (process.env.BUILD_PARALLEL === 'false') {
      config.optimization.minimizer('terser').tap(args => {
        args[0].parallel = false
        return args
      })
    }
  }
})
