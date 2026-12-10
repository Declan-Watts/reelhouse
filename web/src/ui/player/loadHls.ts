/// <reference types="vite/client" />

export async function loadHls() {
  const [{ default: Hls }, { default: workerPath }] = await Promise.all([
    import('hls.js'),
    import('hls.js/dist/hls.worker.js?url'),
  ]);
  return { Hls, workerPath };
}
