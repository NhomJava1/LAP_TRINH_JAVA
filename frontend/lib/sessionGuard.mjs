export function handleHttpAuthFailure({ status, requestToken, currentToken, logout }) {
  if (status !== 401) return false;
  if (!requestToken || requestToken !== currentToken) return false;
  logout();
  return true;
}
