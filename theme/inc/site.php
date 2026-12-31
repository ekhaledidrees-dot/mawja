<?php
/** ثوابت الموقع ونصوص الواجهة باللغتين. */
defined( 'ABSPATH' ) || exit;

const MAWJA_DALW    = 'https://dalw.khaledidrees.com/';
const MAWJA_OWNER   = 'https://khaledidrees.com';
const MAWJA_MAIL    = 'e.khaled.idrees@gmail.com';
/** بيانات الدعم، مطابقة حرفيًا لصفحة الدعم في موقع دلو. لا تُغيَّر إلا من صاحب الموقع. */
const MAWJA_PAY = array(
	'name_ar'  => 'خالد ادريس الخاني',
	'name_en'  => 'Khaled Idrees Al-Khani',
	'sham'     => '402cea97ca3c2015b82def4814d45418',
	'paypal'   => 'fadyamr@gmail.com',
	'whatsapp' => '963951816852',
);
/** أكواد إثبات الملكية لمحركات البحث: 'google-site-verification' => 'xxxx' */
const MAWJA_VERIFY = array();

/** صفحات الميزات بترتيب القائمة: المسار => (الأيقونة، العربي، الإنجليزي، الوصف العربي، الوصف الإنجليزي). */
function mawja_all_features() {
	return array(
		'4g-only'           => array( 'cell', 'تثبيت 4G', '4G only', 'لكل شريحة وضعها، والمكالمات تصل', 'A mode for each SIM, and calls still arrive' ),
		'sim-speed-test'    => array( 'speed', 'سرعة الشريحة', 'SIM speed test', 'قياس كل شريحة ولو كان الواي فاي يعمل', 'Test each SIM even while Wi-Fi is on' ),
		'wifi-check'        => array( 'wifi', 'فحص الواي فاي', 'Wi-Fi check', 'فيه 46 بندًا، ومع كل مشكلة حلها', '46 checks, and a fix beside each problem' ),
		'router'            => array( 'router', 'الراوتر', 'Router', 'كلمات السر والمتصلون والإعدادات', 'Passwords, devices and settings' ),
		'home-quotas'       => array( 'people', 'حصص البيت', 'Home quotas', 'حد بالغيغا لكل شخص، ووقت نوم', 'A limit in GB for each person, and a bedtime' ),
		'data-usage'        => array( 'chart', 'استهلاك البيانات', 'Data usage', 'أي تطبيق يسحب باقتك، وحد لليوم', 'Which app eats your data, and a daily limit' ),
		'block-adult-sites' => array( 'shield', 'حجب المواقع الإباحية', 'Block adult sites', 'على الهاتف ومن الراوتر، برمز قفل', 'On the phone and the router, behind a PIN' ),
		'outage-log'        => array( 'clock', 'سجل الانقطاع', 'Outage log', 'متى انقطع النت وكم دام، لشركة الإنترنت', 'When it dropped and for how long, for your provider' ),
		'quick-check'       => array( 'search', 'الفحص السريع', 'Quick check', 'من الهاتف أم الراوتر أم الشركة أم VPN', 'Phone, router, provider or VPN?' ),
		'5g-only'           => array( 'gauge', 'تثبيت 5G', '5G only', 'وحدها أو مع 4G، أو إيقافها', 'Alone, with 4G, or switched off' ),
		'two-sims'          => array( 'sim', 'شريحتان', 'Two SIMs', 'شريحة للإنترنت وأخرى للمكالمات', 'One SIM for data, one for calls' ),
		'room-signal'       => array( 'room', 'إشارة الغرف', 'Room signal', 'قس كل غرفة واعرف أين تضع الراوتر', 'Measure each room and place the router well' ),
		'connected-devices' => array( 'tv', 'الأجهزة المتصلة', 'Connected devices', 'من على شبكتك، وإيقاف الغريب', 'Who is on your network, and blocking strangers' ),
		'router-password'   => array( 'key', 'كلمة سر الراوتر', 'Router password', 'كلمة الواي فاي وكلمة صفحة الراوتر', 'The Wi-Fi password and the admin password' ),
		'wifi-qr'           => array( 'qr', 'مشاركة برمز QR', 'Wi-Fi QR code', 'يصوّر الضيف الرمز فيتصل', 'Guests scan it and connect' ),
	);
}

/** الميزات التي وصلت صفحاتها فقط. */
function mawja_features() {
	return array_filter( mawja_all_features(), 'mawja_has', ARRAY_FILTER_USE_KEY );
}

/** هل استُوردت هذه الصفحة؟ القائمة يحفظها الاستيراد. */
function mawja_has( $slug ) {
	static $have = null;
	if ( null === $have ) {
		$have = array_flip( (array) get_option( 'mawja_pages', array() ) );
	}
	return isset( $have[ mawja_lang() . '/' . $slug ] );
}

/** أسماء قصيرة لبقية الصفحات في التذييل ومسار التصفح. */
function mawja_names() {
	$names = array(
		'home'            => array( 'الرئيسية', 'Home' ),
		'download'        => array( 'تحميل التطبيق', 'Download' ),
		'features'        => array( 'الميزات', 'Features' ),
		'guide'           => array( 'دليل التفعيل', 'Setup guide' ),
		'compare'         => array( 'مقارنة التطبيقات', 'Compare apps' ),
		'faq'             => array( 'الأسئلة الشائعة', 'FAQ' ),
		'troubleshooting' => array( 'حل المشاكل', 'Troubleshooting' ),
		'verify'          => array( 'التحقق من الملف', 'Verify the file' ),
		'open-source'     => array( 'المصدر المفتوح', 'Open source' ),
		'changelog'       => array( 'سجل التحديثات', 'Changelog' ),
		'support'         => array( 'ادعم موجة', 'Support Mawja' ),
		'cards'           => array( 'موجة في 30 بطاقة', 'Mawja in 30 cards' ),
		'about'           => array( 'صاحب التطبيق', 'Who makes Mawja' ),
		'privacy'         => array( 'الخصوصية', 'Privacy' ),
		'terms'           => array( 'الشروط', 'Terms' ),
		'contact'         => array( 'تواصل', 'Contact' ),
		'blog'            => array( 'المقالات', 'Articles' ),
	);
	foreach ( mawja_all_features() as $slug => $f ) {
		$names[ $slug ] = array( $f[1], $f[2] );
	}
	return $names;
}

function mawja_name( $slug, $lang = null ) {
	$names = mawja_names();
	$lang  = $lang ? $lang : mawja_lang();
	return isset( $names[ $slug ] ) ? $names[ $slug ][ 'en' === $lang ? 1 : 0 ] : '';
}

/** اختيار نص الواجهة حسب لغة الصفحة. */
function mawja_t( $ar, $en ) {
	return 'en' === mawja_lang() ? $en : $ar;
}

/** لغة الصفحة الحالية: en لما تحت /en/، وar لغيره. */
function mawja_lang() {
	static $lang = null;
	if ( null === $lang ) {
		$path = isset( $_SERVER['REQUEST_URI'] ) ? (string) wp_parse_url( wp_unslash( $_SERVER['REQUEST_URI'] ), PHP_URL_PATH ) : '/';
		$base = (string) wp_parse_url( home_url( '/' ), PHP_URL_PATH );
		$path = '/' . ltrim( substr( $path, strlen( rtrim( $base, '/' ) ) ), '/' );
		$lang = preg_match( '#^/en(/|$)#', $path ) ? 'en' : 'ar';
	}
	return $lang;
}

/** رابط صفحة باللغة المطلوبة. */
function mawja_url( $slug, $lang = null ) {
	$lang = $lang ? $lang : mawja_lang();
	$path = 'home' === $slug ? '' : $slug . '/';
	return home_url( ( 'en' === $lang ? '/en/' : '/' ) . $path );
}

/** قيمة من ملف الإصدار. */
function mawja_release( $key ) {
	static $data = null;
	if ( null === $data ) {
		$data = require __DIR__ . '/release.php';
	}
	return isset( $data[ $key ] ) ? $data[ $key ] : '';
}

/** تاريخ بصيغة مقروءة، بأسماء الشهور المستعملة في سوريا ومصر معًا في العربية. */
function mawja_date( $ymd, $lang = null ) {
	$lang = $lang ? $lang : mawja_lang();
	$time = strtotime( $ymd . ' 12:00:00 UTC' );
	if ( 'en' === $lang ) {
		return gmdate( 'j F Y', $time );
	}
	$months = array( 'كانون الثاني (يناير)', 'شباط (فبراير)', 'آذار (مارس)', 'نيسان (أبريل)', 'أيار (مايو)', 'حزيران (يونيو)', 'تموز (يوليو)', 'آب (أغسطس)', 'أيلول (سبتمبر)', 'تشرين الأول (أكتوبر)', 'تشرين الثاني (نوفمبر)', 'كانون الأول (ديسمبر)' );
	return gmdate( 'j', $time ) . ' ' . $months[ (int) gmdate( 'n', $time ) - 1 ] . ' ' . gmdate( 'Y', $time );
}

/** بيانات الصفحة أو المقال المستوردة من ملفه (title، description، faq…). */
function mawja_meta( $id = 0 ) {
	if ( ! $id && is_post_type_archive( 'en_post' ) ) {
		$page = get_page_by_path( 'en/blog' );
		$id   = $page ? $page->ID : 0;
	}
	$id   = $id ? $id : get_queried_object_id();
	$data = $id ? get_post_meta( $id, '_mawja', true ) : array();
	return is_array( $data ) ? $data : array();
}

/** مفتاح الصفحة: مسارها بلا لغة، مثل router. فارغ للمقالات وغيرها. */
function mawja_slug() {
	if ( is_post_type_archive( 'en_post' ) ) {
		return 'blog';
	}
	if ( ! is_page() && ! is_front_page() && ! is_home() ) {
		return '';
	}
	$meta = mawja_meta();
	return isset( $meta['slug'] ) ? $meta['slug'] : '';
}

/** هل الصفحة مقال، بأي لغة؟ */
function mawja_is_article() {
	return is_singular( array( 'post', 'en_post' ) );
}

/** هل الصفحة قسم مقالات، بأي لغة؟ */
function mawja_is_topic() {
	return is_category() || is_tax( 'en_topic' );
}

/** نوع المقالات وتصنيفها في لغة الصفحة. */
function mawja_type() {
	return 'en' === mawja_lang() ? 'en_post' : 'post';
}
function mawja_tax() {
	return 'en' === mawja_lang() ? 'en_topic' : 'category';
}

/** المقال بمساره، في لغة الصفحة أو اللغة المطلوبة. */
function mawja_article( $slug, $lang = null ) {
	$type = 'en' === ( $lang ? $lang : mawja_lang() ) ? 'en_post' : 'post';
	$p    = get_page_by_path( $slug, OBJECT, $type );
	return $p && 'publish' === $p->post_status ? $p : null;
}
