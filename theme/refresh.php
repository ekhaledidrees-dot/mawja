<?php
/**
 * ينشئ صفحات الموقع ومقالاته من ملفات القالب أو يحدّثها. آمن للتكرار.
 *   wp eval-file wp-content/themes/mawja/refresh.php
 *   wp eval-file wp-content/themes/mawja/refresh.php force     (يكتب فوق التعديل اليدوي)
 *   wp eval-file wp-content/themes/mawja/refresh.php live      (يفتح الموقع لمحركات البحث)
 * الصفحة التي عُدّلت من لوحة التحكم لا تُمس بغير force.
 */
if ( ! defined( 'WP_CLI' ) || ! WP_CLI ) {
	exit;
}
$mawja_args = isset( $args ) ? (array) $args : array();
require __DIR__ . '/inc/import.php';
mawja_import( in_array( 'force', $mawja_args, true ), in_array( 'live', $mawja_args, true ) );
