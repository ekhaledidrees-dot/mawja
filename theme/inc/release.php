<?php
/**
 * بيانات الإصدار: هذا الملف الوحيد الذي يتغيّر مع كل نسخة جديدة.
 * Release data: the only file to edit for a new version.
 */
defined( 'ABSPATH' ) || exit;

return array(
	'version'     => '1.8.0',
	'versionCode' => 10,
	'date'        => '2026-12-31',      // تاريخ الإصدار / release date (Y-m-d)
	'size_mb'     => '10',             // الحجم بالميغابايت / size in MB, e.g. 9.8
	'apk'         => '/wp-content/uploads/mawja/mawja-1.8.0.apk',
	'sha256'      => '5d5e8579b84caa64043b79c0e858b8f59146a1b9de072a1c2f79211ac9697214',                // املأه: 64 حرفًا / fill in, 64 hex characters
	'cert'        => '03640c56e3a279870c2100ded7a1c2691ff5b5ac057ade3d0cf62e39dd22090f', // بصمة شهادة التوقيع SHA-256
	// ملفات رسمية سابقة يتعرف عليها فاحص الملف: 'sha256' => 'version'
	'older'       => array( '53464b0aacd3990c3ff5188b67f83bf85c9ad291bd7ca8fae7bfa92b2b50bf8e' => '1.7.0' ),
	'github'      => 'https://github.com/ekhaledidrees-dot/mawja',
);
