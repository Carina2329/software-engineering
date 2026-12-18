import { describe, expect, it } from 'vitest'
import {
  UploadAbortedError,
  UploadStillMergingError,
  type FileUploadInput,
} from '../../src/upload/contracts'
import type {
  FileUploadCancelInput,
  FileUploadCoordinator,
} from '../../src/upload/fileUploadCoordinator'
import { FileUploadSession } from '../../src/upload/fileUploadSession'

const SHA = 'a'.repeat(64)

describe('FileUploadSession', () => {
  it('pauses without losing the digest and resumes without rehashing', async () => {
    const uploadCalls: FileUploadInput[] = []
    const coordinator: Pick<FileUploadCoordinator, 'upload' | 'cancel'> = {
      upload(input) {
        uploadCalls.push(input)
        if (uploadCalls.length === 1) {
          input.onHashReady?.(SHA)
          input.onProgress?.({
            phase: 'UPLOADING',
            percent: 42,
            uploadedChunks: 1,
            totalChunks: 3,
            resumed: false,
          })
          return waitForAbort(input.signal)
        }
        input.onProgress?.({
          phase: 'RECOVERING',
          percent: 50,
          uploadedChunks: 1,
          totalChunks: 3,
          resumed: true,
        })
        return Promise.resolve({
          fileId: '9',
          resumed: true,
          deduplicated: false,
        })
      },
      async cancel() {},
    }
    const session = new FileUploadSession({
      file: new File(['content'], 'paper.pdf'),
      userId: 'user-1',
      coordinator,
    })

    const firstAttempt = session.start()
    expect(session.snapshot.status).toBe('UPLOADING')
    expect(session.snapshot.canPause).toBe(true)
    session.pause()
    expect(session.snapshot.status).toBe('PAUSED')
    await expect(firstAttempt).rejects.toBeInstanceOf(UploadAbortedError)

    const result = await session.resume()

    expect(result.fileId).toBe('9')
    expect(uploadCalls).toHaveLength(2)
    expect(uploadCalls[1].knownSha256).toBe(SHA)
    expect(session.snapshot.status).toBe('COMPLETED')
    expect(session.snapshot.percent).toBe(100)
  })

  it('aborts active work, calls backend cancellation and clears the session', async () => {
    const cancelCalls: FileUploadCancelInput[] = []
    const coordinator: Pick<FileUploadCoordinator, 'upload' | 'cancel'> = {
      upload(input) {
        input.onHashReady?.(SHA)
        input.onProgress?.({
          phase: 'UPLOADING',
          percent: 20,
          uploadedChunks: 0,
          totalChunks: 2,
          resumed: false,
        })
        return waitForAbort(input.signal)
      },
      async cancel(input) {
        cancelCalls.push(input)
      },
    }
    const session = new FileUploadSession({
      file: new File(['content'], 'paper.pdf'),
      userId: 'user-1',
      coordinator,
    })

    const active = session.start()
    const cancellation = session.cancel()
    await Promise.resolve()
    expect(session.snapshot.status).toBe('CANCELLING')
    await cancellation
    await expect(active).rejects.toBeInstanceOf(UploadAbortedError)

    expect(cancelCalls).toEqual([{ userId: 'user-1', sha256: SHA }])
    expect(session.snapshot.status).toBe('CANCELLED')
  })

  it('does not allow cancellation after merge processing has started', async () => {
    let cancelCalled = false
    const coordinator: Pick<FileUploadCoordinator, 'upload' | 'cancel'> = {
      upload(input) {
        input.onProgress?.({
          phase: 'MERGING',
          percent: 90,
          uploadedChunks: 2,
          totalChunks: 2,
          resumed: false,
        })
        return new Promise(() => {})
      },
      async cancel() {
        cancelCalled = true
      },
    }
    const session = new FileUploadSession({
      file: new File(['content'], 'paper.pdf'),
      userId: 'user-1',
      coordinator,
    })

    void session.start()
    expect(session.snapshot.status).toBe('MERGING')
    expect(session.snapshot.canCancel).toBe(false)
    await expect(session.cancel()).rejects.toBeInstanceOf(UploadStillMergingError)
    expect(cancelCalled).toBe(false)
  })

  it('keeps a failed cancellation resumable when the backend still rejects it', async () => {
    const coordinator: Pick<FileUploadCoordinator, 'upload' | 'cancel'> = {
      upload(input) {
        input.onHashReady?.(SHA)
        input.onProgress?.({
          phase: 'UPLOADING',
          percent: 30,
          uploadedChunks: 1,
          totalChunks: 3,
          resumed: false,
        })
        return waitForAbort(input.signal)
      },
      async cancel() {
        throw new UploadStillMergingError('文件正在完成上传，暂时不能取消')
      },
    }
    const session = new FileUploadSession({
      file: new File(['content'], 'paper.pdf'),
      userId: 'user-1',
      coordinator,
    })

    void session.start()
    await expect(session.cancel()).rejects.toBeInstanceOf(UploadStillMergingError)

    expect(session.snapshot.status).toBe('ERROR')
    expect(session.snapshot.canResume).toBe(true)
    expect(session.snapshot.canCancel).toBe(true)
  })
})

function waitForAbort(signal?: AbortSignal): Promise<never> {
  return new Promise<never>((_resolve, reject) => {
    if (signal?.aborted) {
      reject(new UploadAbortedError())
      return
    }
    signal?.addEventListener('abort', () => reject(new UploadAbortedError()), {
      once: true,
    })
  })
}
