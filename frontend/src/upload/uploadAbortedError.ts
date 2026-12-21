/**
 * 用户主动暂停/取消或 AbortSignal 触发后的统一上传中断异常。
 *
 * 上传链路中网络库、Worker 和协调器可能抛出 DOMException/Error，统一转换为本类型后，
 * 会话层才能可靠地区分“用户主动中断”和“网络或服务器真实错误”，从而正确进入 PAUSED 状态。
 */
export class UploadAbortedError extends Error {
  constructor() {
    super('文件上传已暂停')
    this.name = 'UploadAbortedError'
  }
}
