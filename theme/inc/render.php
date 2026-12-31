<?php
/** الرموز {{...}} داخل محتوى الصفحات والمقالات، وأجزاء الواجهة المشتركة. */
defined( 'ABSPATH' ) || exit;

/** صورة من assets/shots: يُختار ملف -en تلقائيًا في الصفحات الإنجليزية إن وُجد. */
function mawja_shot( $name, $alt = '', $caption = '', $eager = false ) {
	static $sizes = null;
	$dir = get_template_directory() . '/assets/shots/';
	if ( null === $sizes ) {
		$json  = is_file( $dir . 'sizes.json' ) ? file_get_contents( $dir . 'sizes.json' ) : '{}';
		$sizes = json_decode( $json, true );
	}
	$file = $name;
	if ( 'en' === mawja_lang() && isset( $sizes[ $name . '-en' ] ) ) {
		$file = $name . '-en';
	}
	// الصفحة الإنجليزية لا تعرض صورة عربية: تظهر وحدها حين يُضاف ملفها الإنجليزي.
	if ( ! isset( $sizes[ $file ] ) || ( 'en' === mawja_lang() && $file === $name ) ) {
		return '';
	}
	$img = sprintf(
		'<img src="%s" width="%d" height="%d" alt="%s" %s decoding="async">',
		esc_url( mawja_asset( 'shots/' . $file . '.webp' ) ),
		$sizes[ $file ][0],
		$sizes[ $file ][1],
		esc_attr( $alt ),
		$eager ? 'loading="eager" fetchpriority="high"' : 'loading="lazy"'
	);
	return '<figure class="shot' . ( $caption ? ' has-cap' : '' ) . '" style="--w:' . round( 400 * $sizes[ $file ][0] / $sizes[ $file ][1] ) . 'px;--a:' . $sizes[ $file ][0] . '/' . $sizes[ $file ][1] . '"><div class="phone">' . $img . '</div>' . ( $caption ? '<figcaption>' . esc_html( $caption ) . '</figcaption>' : '' ) . '</figure>';
}

/** هل توجد هذه اللقطة في لغة الصفحة؟ */
function mawja_has_shot( $name ) {
	return is_file( get_template_directory() . '/assets/shots/' . $name . ( 'en' === mawja_lang() ? '-en' : '' ) . '.webp' );
}

/** رسم الغلاف داخل الصفحة. فارغ إن لم يُولَّد. */
function mawja_cover( $key, $alt = '', $eager = false, $class = '' ) {
	$dir  = get_template_directory() . '/assets/';
	$file = 'covers/' . $key . '.webp';
	if ( ! is_file( $dir . $file ) ) {
		// غلاف بلا لقطة، مشترك بين اللغتين.
		$file = 'covers/x-' . substr( $key, 3 ) . '.webp';
		if ( ! is_file( $dir . $file ) ) {
			return '';
		}
	}
	return '<img class="' . trim( 'cover ' . $class ) . '" src="' . esc_url( mawja_asset( $file ) ) . '" width="960" height="504" alt="' . esc_attr( $alt ) . '" ' . ( $eager ? 'loading="eager" fetchpriority="high"' : 'loading="lazy"' ) . ' decoding="async">';
}

/** موجة الإشارة كما ترسمها الشاشة الرئيسية في التطبيق. */
function mawja_wave() {
	$line = function ( $amp, $phase ) {
		$d = '';
		for ( $x = 0; $x <= 1200; $x += 6 ) {
			$y  = 60 - $amp * sin( $x / 1200 * M_PI ) * sin( $x / 1200 * 7 * 2 * M_PI + $phase );
			$d .= ( $x ? 'L' : 'M' ) . $x . ' ' . round( $y, 1 );
		}
		return $d;
	};
	return '<svg class="wave" viewBox="0 0 1200 120" preserveAspectRatio="none" aria-hidden="true" focusable="false"><path class="b" d="' . $line( 30, 1.4 ) . '"/><path class="a" d="' . $line( 52, 0 ) . '"/></svg>';
}

function mawja_button( $label = '', $class = '' ) {
	return '<a class="btn ' . esc_attr( $class ) . '" href="' . esc_url( mawja_url( 'download' ) ) . '">' . esc_html( $label ? $label : mawja_t( 'تحميل موجة مجانًا', 'Download Mawja free' ) ) . '</a>';
}

/** بصمة قابلة للنسخ، أو جملة صريحة إن لم تُملأ بعد. */
function mawja_hash( $key ) {
	$v = strtolower( preg_replace( '/[^0-9a-fA-F]/', '', (string) mawja_release( $key ) ) );
	if ( 64 !== strlen( $v ) ) {
		return '<p class="hash">' . mawja_t( 'تُنشر البصمة هنا مع الملف.', 'The fingerprint is published here with the file.' ) . '</p>';
	}
	return '<p class="hash"><code dir="ltr">' . $v . '</code> <button type="button" class="copy" data-copy="' . $v . '" data-done="' . esc_attr( mawja_t( 'نُسخت', 'Copied' ) ) . '">' . mawja_t( 'نسخ', 'Copy' ) . '</button></p>';
}

function mawja_download_box() {
	$rows = array(
		array( mawja_t( 'الإصدار', 'Version' ), mawja_release( 'version' ) ),
		array( mawja_t( 'التاريخ', 'Date' ), mawja_date( mawja_release( 'date' ) ) ),
		array( mawja_t( 'الحجم', 'Size' ), mawja_t( 'نحو ' . mawja_release( 'size_mb' ) . ' ميغابايت', 'About ' . mawja_release( 'size_mb' ) . ' MB' ) ),
		array( mawja_t( 'النظام', 'System' ), mawja_t( 'أندرويد 7 فأحدث', 'Android 7 or newer' ) ),
	);
	$h = '<div class="getbox"><a class="btn big" href="' . esc_url( home_url( mawja_release( 'apk' ) ) ) . '" download>' . mawja_t( 'تنزيل ملف APK', 'Get the APK file' ) . '</a><dl>';
	foreach ( $rows as $r ) {
		$h .= '<div><dt>' . $r[0] . '</dt><dd>' . $r[1] . '</dd></div>';
	}
	return $h . '</dl><h2 class="h-small">' . mawja_t( 'بصمة الملف SHA-256', 'File fingerprint, SHA-256' ) . '</h2>' . mawja_hash( 'sha256' ) . '</div>';
}

function mawja_verify_box() {
	$known = (array) mawja_release( 'older' );
	$sha   = strtolower( (string) mawja_release( 'sha256' ) );
	if ( 64 === strlen( $sha ) ) {
		$known[ $sha ] = mawja_release( 'version' );
	}
	$say = array(
		'wait'  => mawja_t( 'نحسب البصمة…', 'Working out the fingerprint…' ),
		'yes'   => mawja_t( 'هذا ملف موجة الرسمي، الإصدار', 'This is the official Mawja file, version' ),
		'no'    => mawja_t( 'لا يطابق أي ملف نشرناه. لا تثبّته.', 'It matches no file we published. Do not install it.' ),
		'none'  => mawja_t( 'لم تُنشر بصمة للمقارنة بعد. هذه بصمة ملفك:', 'No fingerprint to compare with yet. This is your file’s:' ),
		'old'   => mawja_t( 'متصفحك لا يحسب البصمة. جرّب متصفحًا أحدث.', 'Your browser cannot do this. Try a newer one.' ),
	);
	return '<div class="checker" data-known="' . esc_attr( wp_json_encode( (object) $known ) ) . '" data-say="' . esc_attr( wp_json_encode( $say, JSON_UNESCAPED_UNICODE ) ) . '"><label class="btn">' . mawja_t( 'اختيار ملف APK', 'Choose an APK file' ) . '<input type="file" accept=".apk,application/vnd.android.package-archive"></label><p class="out" role="status">' . mawja_t( 'يُفحص داخل متصفحك ولا يُرفع.', 'Checked inside your browser, never uploaded.' ) . '</p><code dir="ltr" hidden></code></div>';
}

/** صندوق الدعم: المبلغ ثم الطريقة ثم الوصل. */
function mawja_give() {
	$p    = MAWJA_PAY;
	$name = mawja_t( $p['name_ar'], $p['name_en'] );
	$copy = function ( $value, $label ) {
		return '<p class="hash"><code dir="ltr">' . esc_html( $value ) . '</code> <button type="button" class="copy" data-copy="' . esc_attr( $value ) . '" data-done="' . esc_attr( mawja_t( 'نُسخ', 'Copied' ) ) . '">' . $label . '</button></p>';
	};
	$say  = mawja_t( 'السلام عليكم، هذه صورة وصل دعم تطبيق موجة ({n}$)', 'Hello, this is my receipt for supporting the Mawja app ({n}$)' );
	$base = 'https://wa.me/' . $p['whatsapp'] . '?text=';
	$sums = array(
		2  => mawja_t( 'شكرًا', 'Thank you' ),
		5  => mawja_t( 'مقترحنا', 'Suggested' ),
		10 => mawja_t( 'دعم كبير', 'Big support' ),
		20 => mawja_t( 'كريم جدًا', 'Very generous' ),
	);
	$h = '<div class="give"><fieldset class="sums"><legend>' . mawja_t( 'اختر المبلغ', 'Choose an amount' ) . '</legend>';
	foreach ( $sums as $n => $t ) {
		$h .= '<input class="sr" type="radio" name="sum" id="sum' . $n . '" value="' . $n . '"' . checked( 5, $n, false ) . '><label for="sum' . $n . '"><b dir="ltr">' . $n . '$</b> ' . $t . '</label>';
	}
	$h .= '</fieldset><div class="ways"><section><h2 class="h-small">' . mawja_t( 'داخل سوريا: شام كاش', 'Inside Syria: Sham Cash' ) . '</h2>';
	$h .= '<img src="' . esc_url( mawja_asset( 'shamcash.png' ) ) . '" width="640" height="640" alt="' . esc_attr( mawja_t( 'رمز شام كاش لدعم تطبيق موجة، باسم ', 'Sham Cash code to support the Mawja app, in the name of ' ) . $name ) . '">';
	$h .= '<p><strong>' . $name . '</strong></p>' . $copy( $p['sham'], mawja_t( 'نسخ الرمز', 'Copy code' ) ) . '</section>';
	$h .= '<section><h2 class="h-small">' . mawja_t( 'خارج سوريا: باي بال', 'Outside Syria: PayPal' ) . '</h2><p>' . mawja_t( 'يستلمه صديق نيابة عني.', 'A friend receives it on my behalf.' ) . '</p>' . $copy( $p['paypal'], mawja_t( 'نسخ البريد', 'Copy email' ) );
	$h .= '<p><a class="btn" href="https://www.paypal.com/" target="_blank" rel="noopener">' . mawja_t( 'فتح باي بال', 'Open PayPal' ) . '</a></p></section></div>';
	$h .= '<p class="say">' . mawja_t( 'في خانة الرسالة اكتب: <strong>دعم تطبيق موجة</strong>', 'In the message field, write: <strong>Support for Mawja app</strong>' ) . '</p>';
	return $h . '<p><a class="more receipt" target="_blank" rel="noopener" data-base="' . esc_attr( $base ) . '" data-say="' . esc_attr( $say ) . '" href="' . esc_url( $base . rawurlencode( str_replace( '{n}', '5', $say ) ) ) . '">' . mawja_t( 'أرسل صورة الوصل على واتساب', 'Send the receipt on WhatsApp' ) . '</a></p></div>';
}

/** البطاقات الثلاثون من content/cards.json، بمجموعات مرتبة. */
function mawja_cards() {
	$file = get_template_directory() . '/content/cards.json';
	$all  = is_file( $file ) ? json_decode( file_get_contents( $file ), true ) : array();
	$lang = mawja_lang();
	$icon = array( 'wave' => 'cell_tower', 'owner' => 'person', 'check' => 'swap_vert', 'heart' => 'favorite', 'support' => 'volunteer_activism', 'cell' => 'cell_tower', 'hold' => 'keep', 'sim' => 'sim_card', 'compare' => 'compare_arrows', 'search' => 'troubleshoot', 'fix' => 'build', 'log' => 'history', 'rooms' => 'meeting_room', 'qr' => 'qr_code_2', 'people' => 'group', 'usage' => 'bar_chart', 'only' => 'apps', 'control' => 'touch_app', 'privacy' => 'visibility_off' );
	$link = array( 2 => 'about', 5 => 'support', 7 => '4g-only', 8 => '4g-only', 9 => '5g-only', 11 => 'sim-speed-test', 12 => 'sim-speed-test', 15 => 'outage-log', 16 => 'wifi-check', 17 => 'wifi-check', 19 => 'router', 20 => 'router', 22 => 'router', 23 => 'home-quotas', 24 => 'home-quotas', 25 => 'data-usage', 26 => 'data-usage', 27 => 'block-adult-sites', 28 => 'block-adult-sites', 29 => 'guide', 30 => 'privacy' );
	$sets = array( 1 => array( 'التطبيق وصاحبه', 'The app and its maker' ), 7 => array( 'شبكة الهاتف', 'Your mobile network' ), 13 => array( 'الفحص والواي فاي', 'Checks and Wi-Fi' ), 19 => array( 'الراوتر والبيت', 'Router and home' ), 25 => array( 'الباقة والحماية', 'Data and protection' ), 29 => array( 'قبل أن تبدأ', 'Before you start' ) );
	$h    = '';
	foreach ( $all as $i => $c ) {
		$n = $i + 1;
		if ( isset( $sets[ $n ] ) ) {
			$h .= ( $h ? '</ol>' : '' ) . '<h2>' . $sets[ $n ][ 'en' === $lang ? 1 : 0 ] . '</h2><ol class="deck" start="' . $n . '" tabindex="0">';
		}
		$t  = $c[ $lang ];
		$ic = isset( $icon[ $c['icon'] ] ) ? $icon[ $c['icon'] ] : $c['icon'];
		$h .= '<li id="card-' . $n . '"><p class="deck-top">' . ( 'owner' === $c['icon'] ? '<img src="' . esc_url( mawja_asset( 'owner.webp' ) ) . '" width="360" height="357" alt="" loading="lazy">' : mawja_icon( $ic ) ) . '<span dir="ltr">' . $n . '/' . count( $all ) . '</span></p><h3>' . esc_html( $t['title'] ) . '</h3>';
		foreach ( explode( "\n\n", $t['text'] ) as $p ) {
			$h .= '<p>' . esc_html( $p ) . '</p>';
		}
		if ( isset( $link[ $n ] ) ) {
			$h .= '<p><a class="more" href="' . esc_url( mawja_url( $link[ $n ] ) ) . '">' . esc_html( mawja_name( $link[ $n ] ) ) . '</a></p>';
		}
		$h .= '</li>';
	}
	return $h . ( $h ? '</ol>' : '' );
}

/** بطاقات مقالات بأغلفتها. */
function mawja_post_cards( $posts, $level = 'h3', $text = false ) {
	$h = '<ul class="post-cards">';
	foreach ( $posts as $p ) {
		$m  = mawja_meta( $p->ID );
		$h .= '<li>' . mawja_cover( mawja_lang() . '-post-' . $p->post_name ) . '<' . $level . '><a href="' . esc_url( get_permalink( $p ) ) . '">' . esc_html( get_the_title( $p ) ) . '</a></' . $level . '>' . ( $text && isset( $m['description'] ) ? '<p>' . esc_html( $m['description'] ) . '</p>' : '' ) . '</li>';
	}
	return $h . '</ul>';
}

/** مقالات صفوفًا: صورة صغيرة بجانب العنوان. */
function mawja_post_rows( $posts, $level = 'h3' ) {
	$h = '<ul class="rows">';
	foreach ( $posts as $p ) {
		$h .= '<li>' . mawja_cover( mawja_lang() . '-post-' . $p->post_name ) . '<' . $level . '><a href="' . esc_url( get_permalink( $p ) ) . '">' . esc_html( get_the_title( $p ) ) . '</a></' . $level . '></li>';
	}
	return $h . '</ul>';
}

/** أحدث مقال من كل قسم، للرئيسية. */
function mawja_latest( $count = 3 ) {
	$pick = array();
	foreach ( get_posts( array( 'post_type' => mawja_type(), 'numberposts' => 60 ) ) as $p ) {
		$t = get_the_terms( $p, mawja_tax() );
		$t = $t && ! is_wp_error( $t ) ? $t[0]->term_id : 0;
		if ( ! isset( $pick[ $t ] ) ) {
			$pick[ $t ] = $p;
		}
	}
	return mawja_post_rows( array_slice( $pick, 0, $count ) );
}

/** بطاقة واحدة تُضغط: أيقونة واسم وسطر قصير. */
function mawja_pick( $slug, $icon, $name, $text ) {
	return '<li><a href="' . esc_url( mawja_url( $slug ) ) . '">' . ( $icon ? mawja_icon( $icon ) : '' ) . '<strong>' . esc_html( $name ) . '</strong><span>' . esc_html( $text ) . '</span></a></li>';
}

/** بطاقات الميزات: أول عدد منها، أو كلها بمجموعاتها حين لا يُذكر عدد. */
function mawja_tools( $limit = 0 ) {
	$all  = mawja_features();
	$en   = 'en' === mawja_lang() ? 1 : 0;
	$list = function ( $slugs ) use ( $all, $en ) {
		$h = '<ul class="picks">';
		foreach ( $slugs as $s ) {
			$h .= isset( $all[ $s ] ) ? mawja_pick( $s, $all[ $s ][0], $all[ $s ][ 1 + $en ], $all[ $s ][ 3 + $en ] ) : '';
		}
		return $h . '</ul>';
	};
	if ( $limit ) {
		return $list( array_slice( array_keys( $all ), 0, $limit ) );
	}
	$h = '';
	foreach ( mawja_feature_groups() as $g ) {
		$h .= '<h2>' . esc_html( $g[0] ) . '</h2>' . $list( $g[1] );
	}
	return $h;
}

/** البدائل: بطاقات بمجموعاتها في صفحة المقارنات. */
function mawja_alt_cards() {
	$all = mawja_alts();
	$en  = 'en' === mawja_lang() ? 1 : 0;
	$h   = '';
	foreach ( array( 'net' => array( 'شبكة الهاتف', 'Mobile network' ), 'wifi speed' => array( 'الواي فاي والسرعة', 'Wi-Fi and speed' ), 'block' => array( 'الباقة والحجب', 'Data and blocking' ), 'router' => array( 'الراوتر', 'Router' ) ) as $g => $t ) {
		$li = '';
		foreach ( $all as $s => $a ) {
			$li .= in_array( $a[1], explode( ' ', $g ), true ) ? mawja_pick( $s, '', mawja_name( $s ), $a[ 2 + $en ] ) : '';
		}
		$h .= $li ? '<h2>' . $t[ $en ] . '</h2><ul class="picks">' . $li . '</ul>' : '';
	}
	return $h;
}

/** البدائل: روابط صغيرة. */
function mawja_alt_chips( $count = 6 ) {
	$pick = array_slice( array_intersect( array( 'fing-alternative', 'speedtest-alternative', 'force-lte-only-alternative', 'netguard-alternative', 'wifi-analyzer-alternative', 'tether-alternative' ), array_keys( mawja_alts() ) ), 0, $count );
	return mawja_chips( array_merge( $pick, array( 'compare' ) ), array( 'compare' => mawja_t( 'كل البدائل', 'All alternatives' ) ) );
}

function mawja_chips( $slugs, $names = array() ) {
	$h = '<ul class="chips">';
	foreach ( $slugs as $s ) {
		$h .= '<li><a href="' . esc_url( mawja_url( $s ) ) . '">' . esc_html( isset( $names[ $s ] ) ? $names[ $s ] : mawja_name( $s ) ) . '</a></li>';
	}
	return $h . '</ul>';
}

/** صف لقطات حقيقية يُمرَّر أفقيًا. */
function mawja_shots_row() {
	$all = array(
		'modes'  => array( 'وضع كل شريحة', 'Each SIM’s mode' ),
		'speed'  => array( 'قياس السرعة', 'Speed test' ),
		'wifi'   => array( 'فحص الواي فاي', 'Wi-Fi check' ),
		'rooms'  => array( 'إشارة الغرف', 'Room signal' ),
		'router' => array( 'الراوتر', 'Router' ),
		'house'  => array( 'حصص البيت', 'Home quotas' ),
		'usage'  => array( 'الاستهلاك', 'Data usage' ),
	);
	$h = '<ul class="shots-row" tabindex="0" aria-label="' . mawja_t( 'صور من التطبيق', 'Screens from the app' ) . '">';
	foreach ( $all as $k => $t ) {
		$t   = mawja_t( $t[0], $t[1] );
		$pic = preg_replace( '/ alt="[^"]*"/', ' alt=""', (string) mawja_shot( $k, $t ) ); // الاسم مكتوب تحت الصورة
		$h  .= $pic ? '<li>' . $pic . '<strong>' . $t . '</strong></li>' : '';
	}
	return $h . '</ul>';
}

/** سطر صاحب التطبيق في الرئيسية. */
function mawja_owner() {
	return '<div class="owner"><img src="' . esc_url( mawja_asset( 'owner.webp' ) ) . '" width="360" height="357" alt="" loading="lazy"><p>' . mawja_t( 'صنعه م. خالد ادريس، ويستمر بدعم من أفادهم.', 'Made by Khaled Idrees, kept going by the people it helps.' ) . '<br><a href="' . esc_url( mawja_url( 'about' ) ) . '">' . mawja_name( 'about' ) . '</a> <a href="' . esc_url( mawja_url( 'support' ) ) . '">' . mawja_name( 'support' ) . '</a></p></div>';
}

/** سطر الدعم في آخر المقال. */
function mawja_support_line() {
	return '<p class="give-line">' . mawja_icon( 'heart' ) . '<span>' . mawja_t( 'أفادك المقال؟ ', 'Did this help? ' ) . '<a href="' . esc_url( mawja_url( 'support' ) ) . '">' . mawja_name( 'support' ) . '</a></span></p>';
}

/** كتل المحتوى المتفق عليها في COMPONENTS.md: أيقونات، لقطات، شريط التحميل، ملاحظات. */
function mawja_blocks( $html ) {
	$html = preg_replace_callback(
		'#<figure class="phone" data-shot="([^"]+)"(?: data-alt="([^"]*)")?[^>]*>(?:\s*<figcaption>(.*?)</figcaption>\s*)?</figure>#su',
		function ( $m ) {
			return mawja_shot( $m[1], isset( $m[2] ) ? html_entity_decode( $m[2], ENT_QUOTES, 'UTF-8' ) : '', isset( $m[3] ) ? wp_strip_all_tags( $m[3] ) : '' );
		},
		$html
	);
	// زر التحميل في أول الصفحة وآخرها فقط، فلا أشرطة وسط المحتوى.
	$html = preg_replace( '#<(aside|div) class="cta">\s*</\1>#', '', $html );
	$html = preg_replace_callback(
		'#<aside class="tip( warn)?">#',
		function ( $m ) {
			return $m[0] . mawja_icon( isset( $m[1] ) ? 'alert' : 'info' );
		},
		$html
	);
	return preg_replace_callback(
		'#<i data-i="([a-z0-9_-]+)"\s*></i>#',
		function ( $m ) {
			return mawja_icon( $m[1] );
		},
		$html
	);
}
add_filter( 'the_content', 'mawja_blocks', 19 );

function mawja_tokens( $html ) {
	if ( false === strpos( $html, '{{' ) ) {
		return $html;
	}
	return preg_replace_callback(
		'/\{\{([a-z_]+)(?:\s+([^}]*))?\}\}/u',
		function ( $m ) {
			$a = isset( $m[2] ) ? array_map( 'trim', explode( '|', $m[2] ) ) : array();
			$g = function ( $i ) use ( $a ) {
				return isset( $a[ $i ] ) ? $a[ $i ] : '';
			};
			switch ( $m[1] ) {
				case 'version':
					return esc_html( mawja_release( 'version' ) );
				case 'size':
					return esc_html( mawja_release( 'size_mb' ) );
				case 'date':
					return esc_html( mawja_date( mawja_release( 'date' ) ) );
				case 'github':
					return esc_url( mawja_release( 'github' ) );
				case 'dalw':
					return MAWJA_DALW;
				case 'support':
					return esc_url( mawja_url( 'support' ) );
				case 'owner':
					return MAWJA_OWNER;
				case 'mail':
					return MAWJA_MAIL;
				case 'sha':
					return mawja_hash( 'sha256' );
				case 'cert':
					return mawja_hash( 'cert' );
				case 'shot':
					return mawja_shot( $g( 0 ), $g( 1 ), $g( 2 ), 'eager' === $g( 3 ) );
				case 'button':
					return mawja_button( $g( 0 ), $g( 1 ) );
				case 'icon':
					return mawja_icon( $g( 0 ) );
				case 'wave':
					return mawja_wave();
				case 'getbox':
					return mawja_download_box();
				case 'checker':
					return mawja_verify_box();
				case 'payname':
					return mawja_t( MAWJA_PAY['name_ar'], MAWJA_PAY['name_en'] );
				case 'paynamear':
					return '<bdi lang="ar">' . MAWJA_PAY['name_ar'] . '</bdi>';
				case 'give':
					return mawja_give();
				case 'cards':
					return mawja_cards();
				case 'latest':
					return mawja_latest( $g( 0 ) ? (int) $g( 0 ) : 3 );
				case 'tools':
					return mawja_tools( (int) $g( 0 ) );
				case 'alts':
					return mawja_alt_cards();
				case 'altchips':
					return mawja_alt_chips( $g( 0 ) ? (int) $g( 0 ) : 6 );
				case 'shotsrow':
					return mawja_shots_row();
				case 'ownerstrip':
					return mawja_owner();
				case 'homefaq':
					return mawja_faq( mawja_meta(), 4 );
			}
			return '';
		},
		$html
	);
}
add_filter( 'the_content', 'mawja_tokens', 20 );

/** يعطي كل عنوان h2 معرّفًا، ويعيد (المحتوى، الفهرس). */
function mawja_toc( $html ) {
	$items = array();
	$html  = preg_replace_callback(
		'#<h2(?![^>]*class="h-small")([^>]*)>(.*?)</h2>#su',
		function ( $m ) use ( &$items ) {
			$id = 's' . ( count( $items ) + 1 );
			if ( preg_match( '/\sid="([^"]+)"/', $m[1], $x ) ) {
				$id = $x[1];
			} else {
				$m[1] .= ' id="' . $id . '"';
			}
			$items[] = array( $id, wp_strip_all_tags( $m[2] ) );
			return '<h2' . $m[1] . '>' . $m[2] . '</h2>';
		},
		$html
	);
	return array( $html, $items );
}

function mawja_toc_html( $items, $faq = false ) {
	if ( $faq ) {
		$items[] = array( 'faq', mawja_t( 'أسئلة شائعة', 'Common questions' ) );
	}
	if ( count( $items ) < 3 ) {
		return '';
	}
	$h = '<details class="toc"><summary>' . mawja_t( 'في هذه الصفحة', 'On this page' ) . '</summary><ol>';
	foreach ( $items as $i ) {
		$h .= '<li><a href="#' . esc_attr( $i[0] ) . '">' . esc_html( $i[1] ) . '</a></li>';
	}
	return $h . '</ol></details>';
}

/** الجداول: كل خلية تحمل اسم عمودها، فيصير الجدول العريض بطاقات على الهاتف بلا تمرير. */
add_filter(
	'the_content',
	function ( $html ) {
		return preg_replace_callback(
			'#<table\b[^>]*>(.*?)</table>#su',
			function ( $m ) {
				$head = preg_match( '#<thead>(.*?)</thead>#su', $m[1], $t ) && preg_match_all( '#<th[^>]*>(.*?)</th>#su', $t[1], $h ) ? array_map( 'wp_strip_all_tags', $h[1] ) : array();
				$cols = count( $head );
				$body = preg_replace_callback(
					'#<tr>(.*?)</tr>#su',
					function ( $r ) use ( $head ) {
						$i = 0;
						return '<tr>' . preg_replace_callback(
							'#<(th|td)\b([^>]*)>#',
							function ( $c ) use ( &$i, $head ) {
								$n = isset( $head[ $i ] ) ? $head[ $i ] : '';
								++$i;
								return 'td' === $c[1] && $n ? '<td data-l="' . esc_attr( $n ) . '"' . $c[2] . '>' : $c[0];
							},
							$r[1]
						) . '</tr>';
					},
					$m[1]
				);
				return '<table' . ( $cols > 3 ? ' class="stack"' : '' ) . '>' . $body . '</table>';
			},
			$html
		);
	},
	21
);

/** يلف كل عنوان h2 ومحتواه في قسم مستقل، فتنفصل الأقسام بوضوح. */
function mawja_sections( $html ) {
	$parts = preg_split( '#(?=<h2\b|<div class="mother")#', $html );
	$out   = array( '' );
	$depth = 0;
	foreach ( $parts as $p ) {
		if ( 0 === $depth && preg_match( '#^<(h2|div class="mother")#', $p ) ) {
			$out[] = $p;
		} else {
			$out[ count( $out ) - 1 ] .= $p;
		}
		$tags   = '(?:div|section|details|aside|figure|ul|ol|table|nav)';
		$depth += preg_match_all( '#<' . $tags . '\b#', $p ) - preg_match_all( '#</' . $tags . '>#', $p );
	}
	$intro = trim( (string) preg_replace( '#<!--.*?-->#s', '', array_shift( $out ) ) );
	$h     = $intro ? '<div class="intro">' . $intro . '</div>' : '';
	foreach ( $out as $p ) {
		$h .= 0 === strpos( $p, '<h2' ) ? '<section class="sec">' . preg_replace( '#^(<h2.*?</h2>)(.*)$#su', '$1<div class="in">$2</div>', trim( $p ) ) . '</section>' : $p;
	}
	return $h;
}

function mawja_faq( $meta, $limit = 0 ) {
	if ( empty( $meta['faq'] ) ) {
		return '';
	}
	$h = '<section class="sec faq"><h2 id="faq">' . mawja_t( 'أسئلة شائعة', 'Common questions' ) . '</h2><div class="in">';
	foreach ( $limit ? array_slice( $meta['faq'], 0, $limit ) : $meta['faq'] as $f ) {
		$h .= '<details><summary>' . esc_html( $f['q'] ) . '</summary><p>' . mawja_tokens( wp_kses( $f['a'], array( 'a' => array( 'href' => true ), 'strong' => array(), 'bdi' => array() ) ) ) . '</p></details>';
	}
	return $h . '</div></section>';
}

/** ما بعد المحتوى: صفحات مفيدة، ثم بطاقات مقالات. تُكمل المقالات من روابطها إلى هذه الصفحة ثم من قسمها. */
function mawja_after( $meta, $count = 3 ) {
	$slug  = isset( $meta['slug'] ) ? $meta['slug'] : '';
	$pages = array();
	$posts = array();
	$add   = function ( $s ) use ( &$posts, $slug ) {
		$p = isset( $posts[ $s ] ) || ( $s === $slug && mawja_is_article() ) ? null : mawja_article( $s );
		if ( $p ) {
			$posts[ $s ] = $p;
		}
	};
	foreach ( isset( $meta['related'] ) ? (array) $meta['related'] : array() as $r ) {
		$r = trim( $r, '/' );
		if ( preg_match( '#^(?:en/)?blog/(.+)$#', $r, $x ) ) {
			$add( $x[1] );
		} elseif ( mawja_has( $r ) && ( $r !== $slug || mawja_is_article() ) ) {
			$pages[ $r ] = mawja_name( $r );
		} else {
			$add( $r );
		}
	}
	$links = get_option( 'mawja_links', array() );
	$lang  = mawja_lang();
	foreach ( isset( $links[ $lang ][ $slug ] ) ? $links[ $lang ][ $slug ] : array() as $s ) {
		if ( count( $posts ) >= $count ) {
			break;
		}
		$add( $s );
	}
	if ( mawja_is_article() && count( $posts ) < $count ) {
		$t = get_the_terms( get_the_ID(), mawja_tax() );
		if ( $t && ! is_wp_error( $t ) ) {
			foreach ( get_posts( array( 'post_type' => mawja_type(), 'numberposts' => $count + 3, 'tax_query' => array( array( 'taxonomy' => mawja_tax(), 'terms' => $t[0]->term_id ) ) ) ) as $p ) {
				if ( count( $posts ) < $count ) {
					$add( $p->post_name );
				}
			}
		}
	}
	if ( mawja_is_article() ) {
		return $posts ? '<nav class="next" aria-labelledby="next"><h2 id="next" class="h-small">' . mawja_t( 'اقرأ أيضًا', 'Read next' ) . '</h2>' . mawja_post_rows( array_slice( $posts, 0, $count ) ) . '</nav>' : '';
	}
	// صفحة بديل: ثلاث بدائل أخرى، من مجموعتها أولًا.
	$alts = mawja_alts();
	if ( isset( $alts[ $slug ] ) ) {
		$group = $alts[ $slug ][1];
		unset( $alts[ $slug ] );
		$near  = array_filter(
			$alts,
			function ( $a ) use ( $group ) {
				return $a[1] === $group || ( 'speed' === $group && 'wifi' === $a[1] );
			}
		);
		$pages = array_fill_keys( array_slice( array_keys( $near + $alts ), 0, 3 ), 1 );
	}
	$pages = array_slice( array_keys( $pages ), 0, 3 );
	return $pages ? '<nav class="wrap useful" aria-labelledby="useful"><h2 id="useful" class="h-small">' . ( isset( mawja_all_alts()[ $slug ] ) ? mawja_t( 'بدائل أخرى', 'Other alternatives' ) : mawja_t( 'صفحات تهمك', 'Useful pages' ) ) . '</h2>' . mawja_chips( $pages ) . '</nav>' : '';
}

/** مسار التصفح: مصفوفة (الاسم، الرابط). */
function mawja_trail() {
	$t = array( array( mawja_name( 'home' ), mawja_url( 'home' ) ) );
	if ( mawja_is_article() || mawja_is_topic() ) {
		$t[] = array( mawja_name( 'blog' ), mawja_url( 'blog' ) );
		$cat = mawja_is_topic() ? get_queried_object() : current( (array) get_the_terms( get_queried_object_id(), mawja_tax() ) );
		if ( $cat instanceof WP_Term ) {
			$t[] = array( $cat->name, get_term_link( $cat ) );
		}
		if ( mawja_is_article() ) {
			$t[] = array( get_the_title(), get_permalink() );
		}
		return $t;
	}
	$slug = mawja_slug();
	if ( $slug && 'home' !== $slug ) {
		if ( isset( mawja_all_features()[ $slug ] ) ) {
			$t[] = array( mawja_name( 'features' ), mawja_url( 'features' ) );
		} elseif ( isset( mawja_all_alts()[ $slug ] ) ) {
			$t[] = array( mawja_name( 'compare' ), mawja_url( 'compare' ) );
		}
		$t[] = array( mawja_name( $slug ), mawja_url( $slug ) );
	}
	return $t;
}

function mawja_crumbs() {
	$t = mawja_trail();
	if ( count( $t ) < 2 ) {
		return '';
	}
	// المقال لا يكرر عنوانه الطويل في المسار.
	$last = mawja_is_article() ? null : array_pop( $t );
	if ( mawja_is_article() ) {
		array_pop( $t );
	}
	$h = '<nav class="crumbs" aria-label="' . mawja_t( 'مسار التصفح', 'Breadcrumb' ) . '"><ol>';
	foreach ( $t as $c ) {
		$h .= '<li><a href="' . esc_url( $c[1] ) . '">' . esc_html( $c[0] ) . '</a></li>';
	}
	if ( $last ) {
		$h .= '<li aria-current="page">' . esc_html( $last[0] ) . '</li>';
	}
	return $h . '</ol></nav>';
}

/** نهاية الصفحة: جملة وزر واحد. */
function mawja_endbar() {
	return '<div class="end"><p>' . mawja_t( 'موجة مجاني، بلا إعلانات ولا حساب.', 'Mawja is free, with no ads and no account.' ) . '</p>' . mawja_button() . '</div>';
}
