const { defineConfig } = require('@vue/cli-service')
module.exports = defineConfig({
  transpileDependencies: true,
  // 内存紧张的机器上可以关掉源码映射（打包内存峰值明显下降）：BUILD_SOURCEMAP=false npm run build
  productionSourceMap: process.env.BUILD_SOURCEMAP !== 'false',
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
    // 生产构建剔除调试输出（第二道保险；源码里的 console.log 已在切片 D 清掉）
    if (process.env.NODE_ENV === 'production') {
      config.optimization.minimizer('terser').tap(args => {
        args[0].terserOptions = args[0].terserOptions || {}
        args[0].terserOptions.compress = Object.assign({}, args[0].terserOptions.compress, {
          pure_funcs: ['console.log', 'console.debug']
        })
        return args
      })
    }
  }
})
