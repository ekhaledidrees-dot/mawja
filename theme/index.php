<?php
/** احتياط: ووردبريس يشترط وجود هذا الملف. */
require __DIR__ . ( mawja_is_article() ? '/single.php' : ( is_singular() ? '/page.php' : ( is_404() || is_search() ? '/404.php' : '/home.php' ) ) );
