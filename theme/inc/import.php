<?php
defined( 'ABSPATH' ) || exit;

/** يقرأ ملف محتوى: تعليق HTML في أوله JSON، ثم المتن. */
function mawja_read( $file ) {
	$raw = ltrim( (string) file_get_contents( $file ), "\xEF\xBB\xBF \r\n\t" );
	if ( ! preg_match( '/^<!--\s*(\{.*?\})\s*-->\s*(.*)$/su', $raw, $m ) ) {
		WP_CLI::warning( 'بلا بيانات JSON: ' . basename( $file ) );
		return null;
	}
	$meta = json_decode( $m[1], true );
	if ( ! is_array( $meta ) || empty( $meta['title'] ) || empty( $meta['slug'] ) ) {
		WP_CLI::warning( 'خطأ في JSON: ' . basename( $file ) . ' ' . json_last_error_msg() );
		return null;
	}
	return array( $meta, trim( $m[2] ), md5( $raw ) );
}

/** ينشئ أو يحدّث عنصرًا واحدًا، ويعيد رقمه. */
function mawja_put( $key, $type, $slug, $title, $file, $extra, $force ) {
	list( $meta, $body, $hash ) = $file;
	$found = get_posts( array( 'post_type' => $type, 'post_status' => 'any', 'numberposts' => 1, 'meta_key' => '_mawja_key', 'meta_value' => $key, 'fields' => 'ids' ) );
	$id    = $found ? (int) $found[0] : 0;
	if ( ! $id ) {
		$path = ( ! empty( $extra['post_parent'] ) ? get_post_field( 'post_name', $extra['post_parent'] ) . '/' : '' ) . $slug;
		$old  = get_page_by_path( $path, OBJECT, $type );
		$id   = $old && (int) $old->post_parent === (int) ( isset( $extra['post_parent'] ) ? $extra['post_parent'] : 0 ) ? $old->ID : 0;
	}
	if ( $id && ! $force ) {
		if ( get_post_meta( $id, '_mawja_src', true ) === $hash ) {
			return array( $id, 'same' );
		}
		$saved = get_post_meta( $id, '_mawja_saved', true );
		if ( $saved && md5( get_post_field( 'post_content', $id, 'raw' ) ) !== $saved ) {
			WP_CLI::warning( 'عُدّلت يدويًا فتُركت كما هي: ' . $key );
			return array( $id, 'kept' );
		}
	}
	$data = array_merge(
		array(
			'post_type'      => $type,
			'post_name'      => $slug,
			'post_title'     => $title,
			'post_content'   => "<!-- wp:html -->\n" . $body . "\n<!-- /wp:html -->",
			'post_status'    => 'publish',
			'comment_status' => 'closed',
			'ping_status'    => 'closed',
		),
		$extra
	);
	if ( $id ) {
		$data['ID'] = $id;
		unset( $data['post_date'] );
	}
	$new = $id ? wp_update_post( wp_slash( $data ), true ) : wp_insert_post( wp_slash( $data ), true );
	if ( is_wp_error( $new ) ) {
		WP_CLI::error( $key . ': ' . $new->get_error_message() );
	}
	update_post_meta( $new, '_mawja', wp_slash( $meta ) );
	update_post_meta( $new, '_mawja_key', $key );
	update_post_meta( $new, '_mawja_src', $hash );
	update_post_meta( $new, '_mawja_saved', md5( get_post_field( 'post_content', $new, 'raw' ) ) );
	return array( $new, $id ? 'updated' : 'created' );
}

function mawja_import( $force, $live ) {
	// الملفات من القالب نفسه، فلا ترشيح يحذف وسومها.
	kses_remove_filters();
	remove_action( 'post_updated', 'wp_save_post_revision' );
	$dir   = get_template_directory() . '/content/';
	$count = array( 'created' => 0, 'updated' => 0, 'same' => 0, 'kept' => 0 );
	$admin = get_users( array( 'role' => 'administrator', 'number' => 1, 'fields' => 'ID' ) );
	$by    = $admin ? array( 'post_author' => (int) $admin[0] ) : array();

	// محتوى التنصيب الافتراضي، في أول تشغيل فقط وإن لم يُلمس. لا يُحذف غيره أبدًا.
	foreach ( get_option( 'mawja_pages' ) ? array() : array( 1, 2 ) as $id ) {
		$p = get_post( $id );
		if ( $p && 'publish' === $p->post_status && $p->post_date === $p->post_modified && ! get_post_meta( $id, '_mawja_key', true ) ) {
			wp_trash_post( $id );
		}
	}

	$ids = array();
	foreach ( array( 'ar', 'en' ) as $lang ) {
		$files = glob( $dir . 'pages/' . $lang . '/*.html' );
		// الرئيسية أولًا: صفحة en هي الأم لبقية الإنجليزية.
		usort(
			$files,
			function ( $a, $b ) {
				return ( 'home.html' === basename( $b ) ) - ( 'home.html' === basename( $a ) );
			}
		);
		foreach ( $files as $f ) {
			$file = mawja_read( $f );
			if ( ! $file ) {
				continue;
			}
			$slug  = $file[0]['slug'];
			$name  = 'en' === $lang && 'home' === $slug ? 'en' : $slug;
			$extra = $by + array( 'post_parent' => 'en' === $lang && 'home' !== $slug ? $ids['en/home'] : 0 );
			$r     = mawja_put( $lang . '/' . $slug, 'page', $name, $file[0]['h1'], $file, $extra, $force );
			$ids[ $lang . '/' . $slug ] = $r[0];
			++$count[ $r[1] ];
		}
	}

	$cats = array(
		'الراوتر'    => 'router',
		'السرعة'     => 'speed',
		'الواي فاي'  => 'wifi',
		'الشبكة'     => 'network',
		'شبكة الجوال' => 'mobile-network',
		'الشريحة'    => 'sim',
		'الباقة'     => 'data',
		'الاستهلاك'  => 'usage',
		'الحماية'    => 'safety',
		'المشاكل'    => 'problems',
	);
	$en_cats = array_combine( array_values( $cats ), array( 'Router', 'Speed', 'Wi-Fi', 'Network', 'Mobile network', 'SIM', 'Data', 'Usage', 'Safety', 'Problems' ) );
	$n       = 0;
	$links   = array();
	$files   = array_merge( glob( $dir . 'articles/*.html' ), glob( $dir . 'articles/en/*.html' ) );
	foreach ( $files as $f ) {
		$file = mawja_read( $f );
		if ( ! $file ) {
			continue;
		}
		$is_en = false !== strpos( $f, '/en/' );
		foreach ( isset( $file[0]['related'] ) ? (array) $file[0]['related'] : array() as $rel ) {
			$links[ $is_en ? 'en' : 'ar' ][ trim( $rel, '/' ) ][] = $file[0]['slug'];
		}
		$name = isset( $file[0]['category'] ) ? trim( $file[0]['category'] ) : 'الشبكة';
		$tax  = $is_en ? 'en_topic' : 'category';
		$want = $is_en ? array_search( $name, $en_cats, true ) : ( isset( $cats[ $name ] ) ? $cats[ $name ] : '' );
		$term = term_exists( $name, $tax );
		if ( ! $term ) {
			$term = wp_insert_term( $name, $tax, array( 'slug' => $want ? $want : ( $is_en ? sanitize_title( $name ) : 'topic-' . substr( md5( $name ), 0, 5 ) ) ) );
			if ( is_wp_error( $term ) ) {
				WP_CLI::error( $term->get_error_message() );
			}
		}
		++$n;
		$extra = $by + array(
			'tax_input'     => array( $tax => array( (int) $term['term_id'] ) ),
			'post_excerpt'  => $file[0]['description'],
			'post_date'     => wp_date( 'Y-m-d H:i:s', time() - 60 * $n ),
		);
		$r = mawja_put( ( $is_en ? 'en_post/' : 'post/' ) . $file[0]['slug'], $is_en ? 'en_post' : 'post', $file[0]['slug'], $file[0]['h1'], $file, $extra, $force );
		wp_set_object_terms( $r[0], array( (int) $term['term_id'] ), $tax );
		++$count[ $r[1] ];
	}

	$set = array(
		'mawja_pages'                  => array_keys( $ids ),
		'mawja_links'                  => $links,
		'show_on_front'                => 'page',
		'page_on_front'                => $ids['ar/home'],
		'page_for_posts'               => $ids['ar/blog'],
		'wp_page_for_privacy_policy'   => $ids['ar/privacy'],
		'blogname'                     => 'موجة',
		'blogdescription'              => 'تطبيق أندرويد للتحكم بالشبكة',
		'default_comment_status'       => 'closed',
		'default_ping_status'          => 'closed',
		'default_pingback_flag'        => 0,
		'users_can_register'           => 0,
		'use_smilies'                  => 0,
	);
	if ( $live ) {
		$set['blog_public'] = 1;
	}
	foreach ( $set as $k => $v ) {
		update_option( $k, $v );
	}
	global $wp_rewrite;
	if ( '/blog/%postname%/' !== get_option( 'permalink_structure' ) ) {
		$wp_rewrite->set_permalink_structure( '/blog/%postname%/' );
	}
	flush_rewrite_rules();
	WP_CLI::success( sprintf( 'أُنشئ %d، حُدّث %d، بلا تغيير %d، تُرك %d', $count['created'], $count['updated'], $count['same'], $count['kept'] ) );
	if ( ! get_option( 'blog_public' ) ) {
		WP_CLI::warning( 'الموقع مخفي عن محركات البحث. شغّل الأمر مع live لفتحه.' );
	}
	foreach ( array( 'sha256', 'cert' ) as $k ) {
		if ( 64 !== strlen( preg_replace( '/[^0-9a-fA-F]/', '', (string) mawja_release( $k ) ) ) ) {
			WP_CLI::warning( 'لم تُملأ في inc/release.php: ' . $k );
		}
	}
	if ( ! is_file( ABSPATH . ltrim( mawja_release( 'apk' ), '/' ) ) ) {
		WP_CLI::warning( 'ملف التطبيق غير مرفوع بعد: ' . mawja_release( 'apk' ) );
	}
}
