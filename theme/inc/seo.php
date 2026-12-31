<?php
/** العنوان والوصف والرابط الأساسي وhreflang وصورة المشاركة وJSON-LD. */
defined( 'ABSPATH' ) || exit;

remove_action( 'wp_head', 'rel_canonical' );

/** كل ما تحتاجه الترويسة عن الصفحة الحالية. */
function mawja_head() {
	static $h = null;
	if ( null !== $h ) {
		return $h;
	}
	$brand = mawja_t( 'موجة', 'Mawja' );
	$h     = array( 'title' => $brand, 'description' => '', 'url' => '', 'image' => '', 'type' => 'website', 'index' => true );
	$paged = max( 1, (int) get_query_var( 'paged' ) );
	if ( is_404() ) {
		$h['title'] = mawja_t( 'الصفحة غير موجودة | موجة', 'Page not found | Mawja' );
		$h['index'] = false;
		return $h;
	}
	if ( mawja_is_topic() ) {
		$cat              = get_queried_object();
		$h['title']       = mawja_t( 'مقالات ' . $cat->name . ' | موجة', $cat->name . ' articles and fixes | Mawja' );
		$h['description'] = $cat->description ? $cat->description : mawja_t( 'مقالات موجة في قسم ' . $cat->name . ': خطوات واضحة لحل مشاكل الإنترنت على هاتفك وفي بيتك.', 'Mawja articles about ' . $cat->name . ': clear steps for fixing internet problems on your phone and at home.' );
		$h['url']         = get_term_link( $cat );
		$img              = mawja_lang() . '-blog';
	} else {
		$m = mawja_meta();
		if ( ! $m ) {
			$h['title'] = is_singular() ? get_the_title( get_queried_object_id() ) . ' | ' . $brand : $brand;
			$h['url']   = is_singular() ? get_permalink( get_queried_object_id() ) : home_url( '/' );
			$img        = mawja_lang() . '-home';
		} else {
			$h['title']       = $m['title'];
			$h['description'] = $m['description'];
			if ( false === strpos( $h['title'], $brand ) && mb_strlen( $h['title'] ) <= 56 ) {
				$h['title'] .= ' | ' . $brand;
			}
			$h['url'] = mawja_is_article() ? get_permalink() : mawja_url( $m['slug'] );
			$img      = mawja_lang() . ( mawja_is_article() ? '-post-' : '-' ) . $m['slug'];
		}
		$h['type'] = mawja_is_article() ? 'article' : 'website';
	}
	if ( $paged > 1 ) {
$n          = mawja_t( '، صفحة ', ', page ' ) . $paged;
		$h['title'] = false !== strpos( $h['title'], ' | ' ) ? str_replace( ' | ', $n . ' | ', $h['title'] ) : $h['title'] . $n;
		$h['description'] = $h['description'] ? $h['description'] . ' ' . mawja_t( 'الصفحة ', 'Page ' ) . $paged . '.' : '';
		$h['url']   = get_pagenum_link( $paged, false );
	}
	if ( ! is_file( get_template_directory() . '/assets/og/' . $img . '.jpg' ) ) {
		$img = mawja_lang() . '-home';
	}
	$h['image'] = get_template_directory_uri() . '/assets/og/' . $img . '.jpg';
	return $h;
}

add_filter(
	'pre_get_document_title',
	function () {
		return mawja_head()['title'];
	},
	99
);
add_filter(
	'wp_robots',
	function ( $r ) {
		if ( mawja_head()['index'] && get_option( 'blog_public' ) ) {
			return array( 'index' => true, 'follow' => true, 'max-image-preview' => 'large', 'max-snippet' => '-1' );
		}
		return array( 'noindex' => true, 'follow' => true );
	},
	99
);

/** النسختان العربية والإنجليزية للصفحة، إن وُجدتا معًا. */
function mawja_pair() {
	static $pair = null;
	if ( null !== $pair ) {
		return $pair;
	}
	$pair = array();
	if ( mawja_is_article() ) {
		$slug = get_post_field( 'post_name', get_queried_object_id() );
		$ar   = mawja_article( $slug, 'ar' );
		$en   = mawja_article( $slug, 'en' );
		if ( $ar && $en ) {
			$pair = array( 'ar' => get_permalink( $ar ), 'en' => get_permalink( $en ) );
		}
		return $pair;
	}
	if ( mawja_is_topic() ) {
		$slug = get_queried_object()->slug;
		$ar   = get_term_by( 'slug', $slug, 'category' );
		$en   = get_term_by( 'slug', $slug, 'en_topic' );
		if ( $ar && $en && $ar->count && $en->count ) {
			$pair = array( 'ar' => get_term_link( $ar ), 'en' => get_term_link( $en ) );
		}
		return $pair;
	}
	$slug = mawja_slug();
	$have = (array) get_option( 'mawja_pages', array() );
	if ( ! $slug || ! in_array( 'ar/' . $slug, $have, true ) || ! in_array( 'en/' . $slug, $have, true ) || get_query_var( 'paged' ) > 1 ) {
		return $pair;
	}
	$pair = array( 'ar' => mawja_url( $slug, 'ar' ), 'en' => mawja_url( $slug, 'en' ) );
	return $pair;
}

function mawja_person() {
	return array(
		'@type'     => 'Person',
		'@id'       => home_url( '/#person' ),
		'name'      => mawja_t( 'خالد ادريس', 'Khaled Idrees' ),
		'jobTitle'  => mawja_t( 'خبير ذكاء اصطناعي وسيو', 'AI and SEO expert' ),
		'url'       => MAWJA_OWNER,
		'image'     => get_template_directory_uri() . '/assets/owner.webp',
		'sameAs'    => array( 'https://www.linkedin.com/in/khaled-idrees-a4707b210/', 'https://www.facebook.com/khald.adrys.894170' ),
	);
}

function mawja_schema() {
	$h     = mawja_head();
	$slug  = mawja_slug();
	$meta  = mawja_is_topic() ? array() : mawja_meta();
	$id    = array( '@id' => home_url( '/#person' ) );
	$graph = array(
		mawja_person(),
		array(
			'@type'         => 'WebSite',
			'@id'           => home_url( '/#website' ),
			'url'           => home_url( '/' ),
			'name'          => 'موجة',
			'alternateName' => 'Mawja',
			'inLanguage'    => array( 'ar', 'en' ),
			'publisher'     => $id,
		),
	);
	if ( in_array( $slug, array( 'home', 'download', 'features' ), true ) ) {
		$app = array(
			'@type'               => 'SoftwareApplication',
			'@id'                 => home_url( '/#app' ),
			'name'                => mawja_t( 'موجة', 'Mawja' ),
			'alternateName'       => mawja_t( 'Mawja', 'موجة' ),
			'description'         => $h['description'],
			'operatingSystem'     => 'Android 7.0+',
			'applicationCategory' => 'UtilitiesApplication',
			'softwareVersion'     => mawja_release( 'version' ),
			'datePublished'       => mawja_release( 'date' ),
			'fileSize'            => mawja_release( 'size_mb' ) . 'MB',
			'downloadUrl'         => home_url( mawja_release( 'apk' ) ),
			'inLanguage'          => array( 'ar', 'en' ),
			'isAccessibleForFree' => true,
			'license'             => 'https://www.gnu.org/licenses/gpl-3.0.html',
			'offers'              => array( '@type' => 'Offer', 'price' => '0', 'priceCurrency' => 'USD' ),
			'featureList'         => array_map(
				function ( $s ) {
					return mawja_name( $s );
				},
				array_keys( mawja_features() )
			),
			'author'              => $id,
			'image'               => $h['image'],
		);
		$graph[] = $app;
	}
	if ( mawja_is_article() ) {
		$graph[] = array(
			'@type'            => 'BlogPosting',
			'@id'              => $h['url'] . '#article',
			'headline'         => get_the_title(),
			'description'      => $h['description'],
			'image'            => array( '@type' => 'ImageObject', 'url' => $h['image'], 'width' => 1200, 'height' => 630 ),
			'datePublished'    => get_post_time( 'c', true ),
			'dateModified'     => get_post_modified_time( 'c', true ),
			'inLanguage'       => mawja_lang(),
			'mainEntityOfPage' => $h['url'],
			'author'           => $id,
			'publisher'        => $id,
			'isPartOf'         => array( '@id' => home_url( '/#website' ) ),
		);
	} elseif ( $h['url'] ) {
		$graph[] = array(
			'@type'       => mawja_is_topic() || 'blog' === $slug ? 'CollectionPage' : ( 'about' === $slug ? 'ProfilePage' : 'WebPage' ),
			'@id'         => $h['url'] . '#page',
			'url'         => $h['url'],
			'name'        => $h['title'],
			'description' => $h['description'],
			'inLanguage'  => mawja_lang(),
			'isPartOf'    => array( '@id' => home_url( '/#website' ) ),
		) + ( 'about' === $slug ? array( 'mainEntity' => $id ) : array() );
	}
	$trail = mawja_trail();
	if ( count( $trail ) > 1 ) {
		$items = array();
		foreach ( $trail as $i => $c ) {
			$items[] = array( '@type' => 'ListItem', 'position' => $i + 1, 'name' => $c[0], 'item' => $c[1] );
		}
		$graph[] = array( '@type' => 'BreadcrumbList', 'itemListElement' => $items );
	}
	if ( ! empty( $meta['faq'] ) ) {
		$graph[] = array(
			'@type'      => 'FAQPage',
			'mainEntity' => array_map(
				function ( $f ) {
					return array( '@type' => 'Question', 'name' => $f['q'], 'acceptedAnswer' => array( '@type' => 'Answer', 'text' => wp_strip_all_tags( mawja_tokens( $f['a'] ) ) ) );
				},
				$meta['faq']
			),
		);
	}
	return array( '@context' => 'https://schema.org', '@graph' => $graph );
}

add_action(
	'wp_head',
	function () {
		$h = mawja_head();
		$o = array();
		if ( $h['description'] ) {
			$o[] = '<meta name="description" content="' . esc_attr( $h['description'] ) . '">';
		}
		foreach ( MAWJA_VERIFY as $k => $v ) {
			$o[] = '<meta name="' . esc_attr( $k ) . '" content="' . esc_attr( $v ) . '">';
		}
		if ( $h['index'] && $h['url'] ) {
			$o[]  = '<link rel="canonical" href="' . esc_url( $h['url'] ) . '">';
			$pair = mawja_pair();
			if ( $pair ) {
				$o[] = '<link rel="alternate" hreflang="ar" href="' . esc_url( $pair['ar'] ) . '">';
				$o[] = '<link rel="alternate" hreflang="en" href="' . esc_url( $pair['en'] ) . '">';
				$o[] = '<link rel="alternate" hreflang="x-default" href="' . esc_url( $pair['en'] ) . '">';
			}
			$og = array(
				'og:type'         => $h['type'],
				'og:site_name'    => mawja_t( 'موجة', 'Mawja' ),
				'og:locale'       => mawja_t( 'ar_AR', 'en_US' ),
				'og:title'        => $h['title'],
				'og:description'  => $h['description'],
				'og:url'          => $h['url'],
				'og:image'        => $h['image'],
				'og:image:type'   => 'image/jpeg',
				'og:image:width'  => '1200',
				'og:image:height' => '630',
				'og:image:alt'    => $h['title'],
			);
			if ( 'article' === $h['type'] ) {
				$og['article:published_time'] = get_post_time( 'c', true );
				$og['article:modified_time']  = get_post_modified_time( 'c', true );
			}
			foreach ( $og as $k => $v ) {
				$o[] = '<meta property="' . $k . '" content="' . esc_attr( $v ) . '">';
			}
			$o[] = '<meta name="twitter:card" content="summary_large_image">';
			$o[] = '<script type="application/ld+json">' . wp_json_encode( mawja_schema(), JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_HEX_TAG ) . '</script>';
		}
		echo implode( "\n", $o ) . "\n"; // phpcs:ignore WordPress.Security.EscapeOutput
	},
	2
);
