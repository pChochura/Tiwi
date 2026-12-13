import { handleIntroDbRequest } from '../server/introDbHandler.js';

export default async function handler(req, res) {
  return handleIntroDbRequest(req, res);
}
