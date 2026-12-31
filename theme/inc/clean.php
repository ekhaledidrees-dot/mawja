<?php
/** تخفيف ووردبريس وإغلاق ما لا يحتاجه الموقع. */
defined( 'ABSPATH' ) || exit;

// واجهة XML-RPC مغلقة كليًا.
if ( defined( 'XMLRPC_REQUEST' ) && XMLRPC_REQUEST ) {
	status_header( 403 );
	exit;
}
add_filter( 'xmlrpc_enabled', '__return_false' );
add_filter( 'pings_open', '__return_false' );
add_filter( 'comments_open', '__return_false' );

add_action(
	'init',
	function () {
		remove_action( 'wp_head', 'wp_generator' );
		remove_action( 'wp_head', 'rsd_link' );
		remove_action( 'wp_head', 'wlwmanifest_link' );
		remove_action( 'wp_head', 'wp_shortlink_wp_head' );
		remove_action( 'template_redirect', 'wp_shortlink_header', 11 );
		remove_action( 'wp_head', 'rest_output_link_wp_head' );
		remove_action( 'template_redirect', 'rest_output_link_header', 11 );
		remove_action( 'wp_head', 'wp_oembed_add_discovery_links' );
		remove_action( 'wp_head', 'wp_oembed_add_host_js' );
		remove_action( 'wp_head', 'adjacent_posts_rel_link_wp_head' );
		remove_action( 'wp_head', 'feed_links_extra', 3 );
		remove_action( 'wp_head', 'feed_links', 2 );
		remove_action( 'wp_head', 'print_emoji_detection_script', 7 );
		remove_action( 'wp_print_styles', 'print_emoji_styles' );
		remove_action( 'wp_enqueue_scripts', 'wp_enqueue_emoji_styles' );
		remove_filter( 'the_content_feed', 'wp_staticize_emoji' );
		remove_action( 'wp_enqueue_scripts', 'wp_enqueue_global_styles' );
		remove_action( 'wp_footer', 'wp_enqueue_global_styles', 1 );
		remove_action( 'wp_enqueue_scripts', 'wp_enqueue_classic_theme_styles' );
		remove_action( 'wp_head', 'wp_print_auto_sizes_contain_css_fix', 1 );
		// المحتوى مكتوب HTML جاهزًا، فلا تعديل آلي عليه.
		foreach ( array( 'wpautop', 'wptexturize', 'convert_smilies' ) as $f ) {
			remove_filter( 'the_content', $f );
			remove_filter( 'the_content', $f, 20 );
		}
		remove_filter( 'the_title', 'wptexturize' );
	}
);
add_filter( 'the_generator', '__return_empty_string' );
add_filter( 'wp_speculation_rules_configuration', '__return_null' );
add_filter( 'wp_img_tag_add_auto_sizes', '__return_false' );
add_filter( 'should_load_separate_core_block_assets', '__return_true' );
add_filter( 'show_recent_comments_widget_style', '__return_false' );
add_filter( 'do_redirect_guess_404_permalink', '__return_false' );

add_action(
	'wp_enqueue_scripts',
	function () {
		foreach ( array( 'wp-block-library', 'wp-block-library-theme', 'classic-theme-styles', 'global-styles' ) as $h ) {
			wp_dequeue_style( $h );
		}
	},
	100
);

// لا صفحات كتّاب، ولا كشف لأسماء المستخدمين.
add_action(
	'template_redirect',
	function () {
		if ( is_author() || is_date() || is_tag() || is_attachment() || is_search() || isset( $_GET['author'] ) ) {
			global $wp_query;
			$wp_query->set_404();
			status_header( 404 );
			nocache_headers();
		}
	},
	0
);
add_filter(
	'rest_endpoints',
	function ( $routes ) {
		if ( ! is_user_logged_in() ) {
			foreach ( array_keys( $routes ) as $r ) {
				if ( 0 === strpos( $r, '/wp/v2/users' ) ) {
					unset( $routes[ $r ] );
				}
			}
		}
		return $routes;
	}
);
add_filter(
	'oembed_response_data',
	function ( $data ) {
		unset( $data['author_name'], $data['author_url'] );
		return $data;
	}
);
add_filter(
	'the_author',
	function ( $name ) {
		return is_admin() ? $name : 'خالد ادريس';
	}
);
add_filter(
	'login_errors',
	function () {
		return 'بيانات الدخول غير صحيحة.';
	}
);

// ترويسات أمان للواجهة العامة. إن أُضيفت لاحقًا أداة خارجية فعدّل سياسة المحتوى هنا.
add_action(
	'send_headers',
	function () {
		if ( is_admin() || headers_sent() ) {
			return;
		}
		header_remove( 'X-Powered-By' );
		header_remove( 'X-Pingback' );
		header( 'X-Content-Type-Options: nosniff' );
		header( 'X-Frame-Options: SAMEORIGIN' );
		header( 'Referrer-Policy: strict-origin-when-cross-origin' );
		header( 'Permissions-Policy: camera=(), microphone=(), geolocation=()' );
		if ( ! is_user_logged_in() ) {
			header( "Content-Security-Policy: default-src 'self'; img-src 'self' data: https://*.google-analytics.com https://*.googletagmanager.com; style-src 'self' 'unsafe-inline'; script-src 'self' https://*.googletagmanager.com; connect-src 'self' https://*.google-analytics.com https://*.analytics.google.com https://*.googletagmanager.com; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'" );
		}
	}
);
add_filter(
	'wp_headers',
	function ( $h ) {
		unset( $h['X-Pingback'] );
		return $h;
	}
);

// خريطة الموقع: بلا مستخدمين ولا وسوم.
add_filter(
	'wp_sitemaps_add_provider',
	function ( $provider, $name ) {
		return 'users' === $name ? false : $provider;
	},
	10,
	2
);
add_filter(
	'wp_sitemaps_taxonomies',
	function ( $t ) {
		unset( $t['post_tag'], $t['post_format'] );
		return $t;
	}
);
