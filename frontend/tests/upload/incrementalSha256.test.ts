import { describe, expect, it } from 'vitest'
import { UploadAbortedError } from '../../src/upload/contracts'
import { hashFileInWorker, type HashWorkerLike } from '../../src/upload/hashFileInWorker'
import { incrementalSha256 } from '../../src/upload/incrementalSha256'
import type { HashWorkerResponse } from '../../src/upload/sha256.worker'

describe('incrementalSha256', () => {
  it('matches the standard SHA-256 vector while reading incrementally', async () => {
    const progress: number[] = []

    const digest = await incrementalSha256(new Blob(['abc']), {
      readSize: 1,
      onProgress: (percent) => progress.push(percent),
    })

    expect(digest).toBe(
      'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad',
    )
    expect(progress.at(0)).toBe(0)
    expect(progress.at(-1)).toBe(100)
  })

  it('rejects with an upload abort error before reading an aborted file', async () => {
    const controller = new AbortController()
    controller.abort()

    await expect(incrementalSha256(new Blob(['abc']), {
      signal: controller.signal,
    })).rejects.toBeInstanceOf(UploadAbortedError)
  })
})

describe('hashFileInWorker', () => {
  it('terminates the worker after completion and returns its digest', async () => {
    const worker = new FakeHashWorker()
    const file = new File(['abc'], 'paper.pdf')
    const progress: number[] = []

    const task = hashFileInWorker(file, {
      workerFactory: () => worker,
      onProgress: (percent) => progress.push(percent),
    })
    const request = worker.sent[0] as { id: string }
    worker.emit({ id: request.id, type: 'progress', percent: 50 })
    worker.emit({
      id: request.id,
      type: 'complete',
      sha256: 'a'.repeat(64),
    })

    await expect(task).resolves.toBe('a'.repeat(64))
    expect(progress).toEqual([50])
    expect(worker.terminated).toBe(true)
  })

  it('terminates the worker when the file selection is replaced or cancelled', async () => {
    const worker = new FakeHashWorker()
    const controller = new AbortController()
    const task = hashFileInWorker(new File(['abc'], 'paper.pdf'), {
      workerFactory: () => worker,
      signal: controller.signal,
    })

    controller.abort()

    await expect(task).rejects.toBeInstanceOf(UploadAbortedError)
    expect(worker.terminated).toBe(true)
  })
})

class FakeHashWorker implements HashWorkerLike {
  sent: unknown[] = []
  terminated = false
  onmessage: ((event: MessageEvent<HashWorkerResponse>) => void) | null = null
  onerror: ((event: { message?: string }) => void) | null = null

  postMessage(message: unknown): void {
    this.sent.push(message)
  }

  terminate(): void {
    this.terminated = true
  }

  emit(message: HashWorkerResponse): void {
    this.onmessage?.({ data: message } as MessageEvent<HashWorkerResponse>)
  }
}
