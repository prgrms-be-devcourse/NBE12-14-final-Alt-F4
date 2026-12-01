-- 같은 이름의 태그가 이미 있으면 먼저 등록된 태그에 공유를 모은다.
UPDATE share_tag_connection link
JOIN tag original_tag ON original_tag.id = link.tag_id
JOIN (
    SELECT name, MIN(id) AS id FROM tag GROUP BY name
) canonical_tag ON canonical_tag.name = original_tag.name
SET link.tag_id = canonical_tag.id
WHERE original_tag.id <> canonical_tag.id;

DELETE duplicate_link
FROM share_tag_connection duplicate_link
JOIN share_tag_connection first_link
  ON first_link.share_id = duplicate_link.share_id
 AND first_link.tag_id = duplicate_link.tag_id
 AND first_link.id < duplicate_link.id;

DELETE duplicate_tag
FROM tag duplicate_tag
JOIN tag first_tag
  ON first_tag.name = duplicate_tag.name
 AND first_tag.id < duplicate_tag.id;

ALTER TABLE tag ADD CONSTRAINT uk_tag_name UNIQUE (name);
