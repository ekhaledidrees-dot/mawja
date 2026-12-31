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
	return '<figure class="shot' . ( $caption ? ' has-cap' : '' ) . '"><div class="phone">' . $img . '</div>' . ( $caption ? '<figcaption>' . esc_html( $caption ) . '</figcaption>' : '' ) . '</figure>';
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
		array( mawja_t( 'النظام', 'System' ), mawja_t( 'أندرويد 8 فأحدث', 'Android 8 or newer' ) ),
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

/** أوضاع الشبكة: اضغط وضعًا ترى ما يعنيه. يعمل بلا JavaScript. */
function mawja_modes() {
	$m = array(
		array( 'نت 4G ومكالمات', '4G + calls', 'النت على 4G، والمكالمات تصل.', 'Internet on 4G, and calls get through.', 'يبقى 3G متاحًا للمكالمات، ثم يعود الهاتف إلى 4G. قد تفوت مكالمة في ثواني العودة.', '3G stays available for calls, then the phone returns to 4G. A call can be missed in the seconds it takes to return.' ),
		array( 'نت 5G/4G ومكالمات', '5G/4G + calls', 'الأسرع المتاح من الاثنين.', 'The better of the two, whichever is there.', 'يناسب من عنده 5G في بعض الأماكن فقط.', 'Good when 5G reaches only some of the places you go.' ),
		array( 'فقط 4G', '4G only', 'لا نزول إلى 3G أبدًا.', 'Never drops to 3G.', 'إن لم يدعم خطك VoLTE فقد لا تصلك المكالمات. التطبيق ينبّهك قبلها.', 'If your line has no VoLTE, calls may not reach you. The app warns you first.' ),
		array( 'تلقائي', 'Auto', 'الهاتف يختار وحده.', 'The phone decides.', 'هكذا يعمل هاتفك قبل موجة، وترجع إليه بضغطة.', 'How your phone worked before Mawja, and one tap brings it back.' ),
	);
	$en = 'en' === mawja_lang() ? 1 : 0;
	$h  = '<div class="modes"><fieldset><legend class="sr">' . mawja_t( 'وضع الشبكة', 'Network mode' ) . '</legend>';
	foreach ( $m as $i => $r ) {
		$h .= '<input class="sr" type="radio" name="mode" id="mode' . $i . '"' . ( $i ? '' : ' checked' ) . '><label for="mode' . $i . '">' . $r[ $en ] . '</label>';
	}
	$h .= '</fieldset>';
	foreach ( $m as $i => $r ) {
		$h .= '<div class="mode m' . $i . '"><p class="say">' . $r[ 2 + $en ] . '</p><p>' . $r[ 4 + $en ] . '</p></div>';
	}
	return $h . '</div>';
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

/** مقالات مختارة للرئيسية: من كل قسم أحدثه، ثم البقية. */
function mawja_latest( $count = 8 ) {
	$posts = get_posts( array( 'post_type' => mawja_type(), 'numberposts' => 60 ) );
	if ( ! $posts ) {
		return '';
	}
	$first = array();
	$rest  = array();
	$seen  = array();
	foreach ( $posts as $p ) {
		$t = get_the_terms( $p, mawja_tax() );
		$t = $t && ! is_wp_error( $t ) ? $t[0]->term_id : 0;
		if ( isset( $seen[ $t ] ) && $seen[ $t ] >= 2 ) {
			$rest[] = $p;
		} else {
			$seen[ $t ] = isset( $seen[ $t ] ) ? $seen[ $t ] + 1 : 1;
			$first[]    = $p;
		}
	}
	return '<section class="tint"><div class="wrap"><h2>' . mawja_t( 'من المقالات', 'From the articles' ) . '</h2>' . mawja_post_cards( array_slice( array_merge( $first, $rest ), 0, $count ) ) . '<p><a class="btn ghost" href="' . esc_url( mawja_url( 'blog' ) ) . '">' . mawja_t( 'كل المقالات', 'All articles' ) . '</a></p></div></section>';
}

/** شبكة الأدوات: الثلاث الأولى كبيرة بصورة، والبقية بطاقات. */
function mawja_bento( $limit = 0 ) {
	$big = array( '4g-only' => 'modecards', 'sim-speed-test' => 'compare', 'home-quotas' => 'house' );
	$h   = '<div class="bento">';
	$n   = 0;
	foreach ( mawja_features() as $slug => $f ) {
		if ( $limit && ++$n > $limit ) {
			break;
		}
		$en   = 'en' === mawja_lang() ? 1 : 0;
		$shot = isset( $big[ $slug ] ) && mawja_has_shot( $big[ $slug ] ) ? $big[ $slug ] : '';
		$h   .= '<a class="tool' . ( $shot ? ' big b-' . $slug : '' ) . '" href="' . esc_url( mawja_url( $slug ) ) . '"><span class="tool-t">' . mawja_icon( $f[0] ) . '<strong>' . esc_html( $f[ 1 + $en ] ) . '</strong><span>' . esc_html( $f[ 3 + $en ] ) . '</span></span>' . ( $shot ? mawja_shot( $shot ) : '' ) . '</a>';
	}
	return $h . '</div>';
}

/** صف لقطات حقيقية يُمرَّر أفقيًا. */
function mawja_shots_row() {
	$all = array(
		'modes'   => array( 'نوع الشبكة لكل شريحة', 'A mode for each SIM' ),
		'speed'   => array( 'قياس سرعة الشريحة', 'SIM speed test' ),
		'wifi'    => array( 'فحص الواي فاي', 'Wi-Fi check' ),
		'rooms'   => array( 'إشارة الغرف', 'Signal in each room' ),
		'router'  => array( 'الراوتر وسرعة الخط', 'Router and line speed' ),
		'house'   => array( 'حصص البيت', 'Home quotas' ),
		'usage'   => array( 'استهلاك التطبيقات', 'Data use per app' ),
		'block'   => array( 'المنع', 'Blocking' ),
	);
	$h = '<ul class="shots-row" tabindex="0" aria-label="' . mawja_t( 'صور من التطبيق', 'Screens from the app' ) . '">';
	foreach ( $all as $k => $t ) {
		$t   = mawja_t( $t[0], $t[1] );
		$pic = preg_replace( '/ alt="[^"]*"/', ' alt=""', (string) mawja_shot( $k, $t ) ); // الاسم مكتوب تحت الصورة
		$h  .= $pic ? '<li>' . $pic . '<strong>' . $t . '</strong></li>' : '';
	}
	return $h . '</ul>';
}

/** شريط صاحب التطبيق. */
function mawja_owner() {
	return '<section class="wrap owner"><img src="' . esc_url( mawja_asset( 'owner.webp' ) ) . '" width="360" height="357" alt="' . mawja_t( 'م. خالد ادريس', 'Khaled Idrees' ) . '" loading="lazy"><div><h2>' . mawja_t( 'صنعته ليكون مجانيًا، وبدعمك يستمر', 'Made to be free. Your support keeps it going' ) . '</h2><p>' . mawja_t( 'م. خالد ادريس، خبير ذكاء اصطناعي (AI) وتحسين محركات البحث (SEO). أحوّل التطبيقات المدفوعة المليئة بالإعلانات إلى تطبيقات مجانية. إن أفادك موجة فادعمه بما تقدر، أو ادعُ لوالدتي.', 'I’m Khaled Idrees, an AI and SEO expert. I turn paid, ad-filled apps into free ones. If Mawja helped you, support it with what you can, or say a prayer for my mother.' ) . '</p><p class="links"><a class="btn" href="' . esc_url( mawja_url( 'support' ) ) . '">' . mawja_name( 'support' ) . '</a> <a class="btn ghost" href="' . esc_url( mawja_url( 'about' ) ) . '">' . mawja_name( 'about' ) . '</a></p></div></section>';
}

/** شريط الدعم الهادئ في آخر الصفحات. */
function mawja_support_strip() {
	return '<aside class="give-strip">' . mawja_icon( 'heart' ) . '<p>' . mawja_t( '<strong>أفادك هذا؟</strong> موجة بلا إعلانات، ويستمر بدعم من أفادهم. 5 دولارات تكفي، أو دعوة لوالدتي.', '<strong>Did this help?</strong> Mawja has no ads and lives on support from the people it helps. $5 is plenty, or a prayer for my mother.' ) . '</p><a class="btn ghost small" href="' . esc_url( mawja_url( 'support' ) ) . '">' . mawja_name( 'support' ) . '</a></aside>';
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
	$html = preg_replace( '#<aside class="cta">\s*</aside>#', mawja_endbar(), $html );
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
				case 'modes':
					return mawja_modes();
				case 'payname':
					return mawja_t( MAWJA_PAY['name_ar'], MAWJA_PAY['name_en'] );
				case 'paynamear':
					return '<bdi lang="ar">' . MAWJA_PAY['name_ar'] . '</bdi>';
				case 'give':
					return mawja_give();
				case 'cards':
					return mawja_cards();
				case 'latest':
					return mawja_latest( 8 );
				case 'bento':
					return mawja_bento( (int) $g( 0 ) );
				case 'shotsrow':
					return mawja_shots_row();
				case 'ownerstrip':
					return mawja_owner();
				case 'homefaq':
					return mawja_faq( mawja_meta() );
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

/** جداول المحتوى داخل إطار يتمرر وحده. */
add_filter(
	'the_content',
	function ( $html ) {
$n    = 0;
		$html = preg_replace_callback(
			'#(?<!tabindex="0">)<table\b[^>]*>(?=(.{0,900}))#su',
			function ( $m ) use ( &$n ) {
				$n++;
				// اسم فريد لكل جدول من رؤوس أعمدته، لقارئات الشاشة.
				$th = preg_match_all( '#<th[^>]*>(.*?)</th>#su', explode( '</tr>', $m[1] )[0], $h ) ? implode( mawja_t( '، ', ', ' ), array_filter( array_map( 'trim', array_map( 'wp_strip_all_tags', $h[1] ) ) ) ) : '';
				return '<div class="table" tabindex="0" role="region" aria-label="' . esc_attr( mawja_t( 'جدول ', 'Table ' ) . $n . ( $th ? ': ' . $th : '' ) ) . '">' . $m[0];
			},
			$html
		);
		return str_replace( '</table>', '</table></div>', $html );
	},
	21
);

function mawja_faq( $meta ) {
	if ( empty( $meta['faq'] ) ) {
		return '';
	}
	$h = '<section class="faq"><h2 id="faq">' . mawja_t( 'أسئلة شائعة', 'Common questions' ) . '</h2>';
	foreach ( $meta['faq'] as $f ) {
		$h .= '<details><summary>' . esc_html( $f['q'] ) . '</summary><p>' . mawja_tokens( wp_kses( $f['a'], array( 'a' => array( 'href' => true ), 'strong' => array(), 'bdi' => array() ) ) ) . '</p></details>';
	}
	return $h . '</section>';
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
	$h = '';
	if ( $pages ) {
		$h .= '<nav class="useful" aria-labelledby="useful"><h2 id="useful" class="h-small">' . mawja_t( 'صفحات تهمك', 'Useful pages' ) . '</h2><ul class="chips">';
		foreach ( $pages as $r => $n ) {
			$h .= '<li><a href="' . esc_url( mawja_url( $r ) ) . '">' . esc_html( $n ) . '</a></li>';
		}
		$h .= '</ul></nav>';
	}
	if ( $posts ) {
		$h .= '<section class="next" aria-labelledby="next"><h2 id="next" class="h-small">' . mawja_t( 'اقرأ أيضًا', 'Read next' ) . '</h2>' . mawja_post_cards( array_slice( $posts, 0, $count ) ) . '</section>';
	}
	return $h;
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

function mawja_endbar() {
	return '<div class="cta"><img src="' . esc_url( mawja_asset( 'icon.svg' ) ) . '" width="52" height="52" alt="" loading="lazy"><p>' . mawja_t( '<strong>موجة</strong> مجاني، بلا إعلانات، ومفتوح المصدر.', '<strong>Mawja</strong> is free, ad-free and open source.' ) . '</p>' . mawja_button( mawja_t( 'تحميل التطبيق', 'Download the app' ) ) . '</div>';
}
