<!doctype html>
<html <?php language_attributes(); ?>>
<head>
<meta charset="<?php bloginfo( 'charset' ); ?>">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="theme-color" content="#FAFBFE" media="(prefers-color-scheme: light)">
<meta name="theme-color" content="#10131B" media="(prefers-color-scheme: dark)">
<link rel="preload" href="<?php echo esc_url( get_template_directory_uri() . '/assets/fonts/plex-regular.woff2' ); ?>" as="font" type="font/woff2" crossorigin>
<link rel="preload" href="<?php echo esc_url( get_template_directory_uri() . '/assets/fonts/plex-semibold.woff2' ); ?>" as="font" type="font/woff2" crossorigin>
<link rel="icon" href="<?php echo esc_url( mawja_asset( 'icon.svg' ) ); ?>" type="image/svg+xml">
<link rel="icon" href="<?php echo esc_url( mawja_asset( 'icon-192.png' ) ); ?>" sizes="192x192" type="image/png">
<link rel="apple-touch-icon" href="<?php echo esc_url( mawja_asset( 'icon-180.png' ) ); ?>">
<?php wp_head(); ?>
</head>
<body <?php body_class(); ?>>
<?php wp_body_open(); ?>
<a class="skip" href="#main"><?php echo mawja_t( 'إلى المحتوى', 'Skip to content' ); ?></a>
<?php
$mawja_now   = mawja_slug();
$mawja_other = 'en' === mawja_lang() ? 'ar' : 'en';
$mawja_pair  = mawja_pair();
$mawja_cur   = function ( $slug ) use ( $mawja_now ) {
	return $slug === $mawja_now ? ' aria-current="page"' : '';
};
?>
<header class="top"><div class="wrap">
	<a class="brand" href="<?php echo esc_url( mawja_url( 'home' ) ); ?>"><img src="<?php echo esc_url( mawja_asset( 'icon.svg' ) ); ?>" width="36" height="36" alt=""><?php echo mawja_t( 'موجة', 'Mawja' ); ?></a>
	<nav id="menu" class="nav" aria-label="<?php echo mawja_t( 'القائمة الرئيسية', 'Main menu' ); ?>">
		<details class="drop" name="menu"><summary><?php echo mawja_t( 'الميزات', 'Features' ); ?></summary>
			<ul class="tools">
			<?php foreach ( mawja_features() as $s => $f ) : ?>
				<li><a href="<?php echo esc_url( mawja_url( $s ) ); ?>"<?php echo $mawja_cur( $s ); ?>><?php echo mawja_icon( $f[0] ) . esc_html( mawja_name( $s ) ); ?></a></li>
			<?php endforeach; ?>
				<li><a class="all" href="<?php echo esc_url( mawja_url( 'features' ) ); ?>"<?php echo $mawja_cur( 'features' ); ?>><?php echo mawja_t( 'كل الميزات', 'All features' ); ?></a></li>
			</ul>
		</details>
		<details class="drop" name="menu"><summary><?php echo mawja_t( 'المساعدة', 'Help' ); ?></summary>
			<ul>
			<?php foreach ( array( 'guide', 'cards', 'faq', 'troubleshooting', 'compare', 'verify', 'about', 'contact' ) as $s ) : ?>
				<li><a href="<?php echo esc_url( mawja_url( $s ) ); ?>"<?php echo $mawja_cur( $s ); ?>><?php echo esc_html( mawja_name( $s ) ); ?></a></li>
			<?php endforeach; ?>
			</ul>
		</details>
		<a href="<?php echo esc_url( mawja_url( 'blog' ) ); ?>"<?php echo $mawja_cur( 'blog' ); ?>><?php echo mawja_name( 'blog' ); ?></a>
		<a class="lang" lang="<?php echo $mawja_other; ?>" hreflang="<?php echo $mawja_other; ?>" href="<?php echo esc_url( $mawja_pair ? $mawja_pair[ $mawja_other ] : mawja_url( 'home', $mawja_other ) ); ?>"><?php echo mawja_t( 'English', 'العربية' ); ?></a>
		<a class="btn ghost small" href="<?php echo esc_url( mawja_url( 'support' ) ); ?>"<?php echo $mawja_cur( 'support' ); ?>><?php echo mawja_icon( 'heart' ) . mawja_name( 'support' ); ?></a>
	</nav>
	<a class="btn small" href="<?php echo esc_url( mawja_url( 'download' ) ); ?>"><?php echo mawja_t( 'تحميل', 'Download' ); ?></a>
	<button class="burger" type="button" aria-expanded="false" aria-controls="menu"><?php echo mawja_t( 'القائمة', 'Menu' ); ?></button>
</div></header>
<main id="main">
