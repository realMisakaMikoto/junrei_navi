/** What a promise comes to if that takes no longer than `millis`; otherwise nothing, while it goes on. */
export async function within<T>(planned: Promise<T>, millis: number): Promise<T | undefined> {
  let timer: NodeJS.Timeout | undefined;
  const timeUp = new Promise<undefined>((resolve) => {
    timer = setTimeout(() => resolve(undefined), millis);
  });
  try {
    return await Promise.race([planned, timeUp]);
  } finally {
    clearTimeout(timer);
  }
}
