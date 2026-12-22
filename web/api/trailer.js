import { handleTrailerRequest } from '../server/trailerHandler.js';

export default async function handler(req, res) {
  return handleTrailerRequest(req, res);
}
