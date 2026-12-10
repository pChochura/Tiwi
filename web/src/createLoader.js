// Memoises a dynamic import so preloading and React.lazy share one request.
// A failed import is not cached, so a later attempt can retry.
export function createLoader(importer) {
  let promise = null;
  return () => {
    if (!promise) {
      promise = importer().catch((error) => {
        promise = null;
        throw error;
      });
    }
    return promise;
  };
}
