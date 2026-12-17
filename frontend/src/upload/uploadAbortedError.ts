export class UploadAbortedError extends Error {
  constructor() {
    super('文件上传已暂停')
    this.name = 'UploadAbortedError'
  }
}
