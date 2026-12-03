CREATE TABLE explore_home_categories (
    id BIGINT NOT NULL AUTO_INCREMENT,
    display_order INT NOT NULL,
    category_name VARCHAR(50) NOT NULL,
    share_ids TEXT NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_explore_home_categories_order (display_order, id)
);
