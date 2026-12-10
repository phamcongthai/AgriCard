WITH removed AS (
    DELETE FROM cards
    WHERE :'all_cards'::boolean OR crypto_version < 2
    RETURNING id, request_id
)
UPDATE card_requests AS r
SET status = 'REVOKED', note = 'Card reset for AES/RSA reissue', updated_at = now()
WHERE r.id IN (SELECT request_id FROM removed)
  -- This statement sees the pre-delete snapshot. Check which card IDs actually survived.
  AND NOT EXISTS (
      SELECT 1 FROM cards AS c
      WHERE c.request_id = r.id AND c.id NOT IN (SELECT id FROM removed)
  );
