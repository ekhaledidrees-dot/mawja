<?php
/** قالب موجة: خفيف، بلا إضافات ولا طلبات خارجية. */
defined( 'ABSPATH' ) || exit;

require __DIR__ . '/inc/site.php';
require __DIR__ . '/inc/icons.php';
require __DIR__ . '/inc/render.php';
require __DIR__ . '/inc/seo.php';
require __DIR__ . '/inc/clean.php';

add_action(
	'after_setup_theme',
	function () {
		add_theme_support( 'html5', array( 'script', 'style', 'search-form' ) );
		add_theme_support( 'title-tag' );
		add_theme_support( 'post-thumbnails' );
	}
);

function mawja_asset( $path ) {
	$file = get_template_directory() . '/assets/' . $path;
	return get_template_directory_uri() . '/assets/' . $path . '?v=' . ( is_file( $file ) ? filemtime( $file ) : 1 );
}

add_action(
	'wp_enqueue_scripts',
	function () {
		$dir = get_template_directory();
		wp_enqueue_style( 'mawja', get_stylesheet_uri(), array(), (string) filemtime( $dir . '/style.css' ) );
		wp_enqueue_script( 'mawja', get_template_directory_uri() . '/assets/site.js', array(), (string) filemtime( $dir . '/assets/site.js' ), array( 'strategy' => 'defer' ) );
		if ( MAWJA_GTM && ! is_user_logged_in() ) {
			wp_enqueue_script( 'mawja-tag', get_template_directory_uri() . '/assets/tag.js', array(), (string) filemtime( $dir . '/assets/tag.js' ), array( 'strategy' => 'defer' ) );
		}
		if ( 'verify' === mawja_slug() ) {
			wp_enqueue_script( 'mawja-verify', get_template_directory_uri() . '/assets/verify.js', array(), (string) filemtime( $dir . '/assets/verify.js' ), array( 'strategy' => 'defer' ) );
		}
	}
);

// المقالات الإنجليزية نوع مستقل، ليكون لكل مقال المسار نفسه في اللغتين: /blog/x/ و/en/blog/x/.
add_action(
	'init',
	function () {
		register_taxonomy(
			'en_topic',
			'en_post',
			array( 'label' => 'English topics', 'public' => true, 'hierarchical' => true, 'show_in_rest' => true, 'rewrite' => array( 'slug' => 'en/blog/category', 'with_front' => false ) )
		);
		register_post_type(
			'en_post',
			array( 'label' => 'English articles', 'public' => true, 'has_archive' => 'en/blog', 'show_in_rest' => true, 'menu_icon' => 'dashicons-translation', 'supports' => array( 'title', 'editor', 'excerpt', 'author', 'revisions' ), 'taxonomies' => array( 'en_topic' ), 'rewrite' => array( 'slug' => 'en/blog', 'with_front' => false, 'feeds' => false ) )
		);
	},
	5
);

add_filter(
	'script_loader_tag',
	function ( $tag, $handle ) {
		return 'mawja-tag' === $handle ? str_replace( '<script ', '<script data-id="' . esc_attr( MAWJA_GTM ) . '" ', $tag ) : $tag;
	},
	10,
	2
);

add_filter(
	'language_attributes',
	function () {
		return 'en' === mawja_lang() ? 'lang="en" dir="ltr"' : 'lang="ar" dir="rtl"';
	}
);

add_action(
	'pre_get_posts',
	function ( $q ) {
		if ( ! is_admin() && $q->is_main_query() && ( $q->is_home() || $q->is_category() || $q->is_post_type_archive( 'en_post' ) || $q->is_tax( 'en_topic' ) ) ) {
			$q->set( 'posts_per_page', 18 );
		}
	}
);
