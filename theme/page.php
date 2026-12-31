<?php
get_header();
the_post();
$m    = mawja_meta();
$slug = isset( $m['slug'] ) ? $m['slug'] : '';
$raw  = apply_filters( 'the_content', get_the_content() );
$side = function ( $toc ) use ( $m ) {
	return mawja_toc_html( $toc, ! empty( $m['faq'] ) );
};
if ( 'home' === $slug ) {
	// الجزء النصي من الرئيسية له فهرس مثل بقية الصفحات.
	echo preg_replace_callback( // phpcs:ignore WordPress.Security.EscapeOutput -- محتوى الموقع نفسه.
		'#<!--text-->(.*)<!--/text-->#su',
		function ( $x ) {
			list( $html, $toc ) = mawja_toc( $x[1] );
			return '<div class="wrap body">' . mawja_toc_html( $toc ) . '<div class="prose">' . $html . '</div></div>';
		},
		$raw
	);
	get_footer();
	return;
}
list( $html, $toc ) = mawja_toc( $raw );
$h1    = isset( $m['h1'] ) ? $m['h1'] : get_the_title();
$tool  = isset( mawja_all_features()[ $slug ] );
$plain = in_array( $slug, array( 'privacy', 'terms', 'contact', 'changelog' ), true );
$me    = 'about' === $slug ? '<img class="me" src="' . esc_url( mawja_asset( 'owner.webp' ) ) . '" width="360" height="357" alt="' . esc_attr( mawja_t( 'م. خالد ادريس، صاحب تطبيق موجة', 'Khaled Idrees, the maker of Mawja' ) ) . '">' : '';
$pic   = $me || $plain ? '' : mawja_cover( mawja_lang() . '-' . $slug, '', true );
?>
<article class="<?php echo $pic ? 'has-cover' : ( $me ? 'has-me' : 'plain' ); ?>">
	<header class="wrap head">
		<div>
			<?php echo mawja_crumbs(); ?>
			<h1><?php echo str_replace( 'Wi-Fi', '<span class="nb">Wi-Fi</span>', esc_html( $h1 ) ); ?></h1>
			<?php if ( ! empty( $m['lead'] ) ) : ?>
			<p class="lead"><?php echo esc_html( $m['lead'] ); ?></p>
			<?php endif; ?>
			<?php if ( $tool || in_array( $slug, array( 'features', 'compare', 'cards' ), true ) ) : ?>
			<p><?php echo mawja_button(); ?></p>
			<?php endif; ?>
		</div>
		<?php echo $pic . $me; ?>
	</header>
	<div class="wrap body <?php echo in_array( $slug, array( 'compare', 'cards', 'features' ), true ) ? 'wide' : ( in_array( $slug, array( 'download', 'verify', 'support' ), true ) ? 'tool-first' : '' ); ?>">
		<?php echo $side( $toc ); ?>
		<div class="prose">
		<?php echo $html; ?>
		<?php echo mawja_faq( $m ); ?>
		<?php echo $plain || in_array( $slug, array( 'support', 'about' ), true ) ? '' : mawja_support_strip(); ?>
		<?php echo mawja_after( $m ); ?>
		</div>
	</div>
	<?php if ( ! $plain && ! in_array( $slug, array( 'download', 'support' ), true ) ) : ?>
	<div class="wrap end"><?php echo mawja_endbar(); ?></div>
	<?php endif; ?>
</article>
<?php
get_footer();
