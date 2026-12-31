<?php get_header(); ?>
<div class="wrap head plain lost"><div>
	<?php echo mawja_wave(); ?>
	<h1><?php echo mawja_t( 'لا إشارة في هذه الصفحة', 'No signal on this page' ); ?></h1>
	<p class="lead"><?php echo mawja_t( 'الرابط قديم أو فيه خطأ.', 'The link is old or has a typo.' ); ?></p>
	<p class="links"><a class="btn" href="<?php echo esc_url( mawja_url( 'home' ) ); ?>"><?php echo mawja_t( 'الصفحة الرئيسية', 'Home page' ); ?></a> <a class="more" href="<?php echo esc_url( mawja_url( 'features' ) ); ?>"><?php echo mawja_t( 'كل الميزات', 'All features' ); ?></a></p>
</div></div>
<?php
get_footer();
